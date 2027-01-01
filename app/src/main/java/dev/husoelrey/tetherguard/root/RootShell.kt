package dev.husoelrey.tetherguard.root

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

data class ShellResult(
  val exitCode: Int,
  val stdout: String,
  val stderr: String = ""
) {
  val isSuccess: Boolean get() = exitCode == 0
}

interface ShellExecutor {
  suspend fun exec(command: String): ShellResult
  suspend fun isRootAvailable(): Boolean
  fun detectedSuPath(): String?
  fun close() {}
}

/**
 * Single persistent `su` shell session to avoid spawning a new su process on every poll.
 * Automatically discovers standard Magisk/KernelSU/APatch su locations including `/debug_ramdisk/su`.
 */
class PersistentRootShell : ShellExecutor {
  private val mutex = Mutex()
  private var process: Process? = null
  private var writer: BufferedWriter? = null
  private var reader: BufferedReader? = null
  @Volatile
  private var suPath: String? = null

  override fun detectedSuPath(): String? = suPath

  private fun findSuCandidates(): List<String> {
    val candidates = listOf(
      "su",
      "/debug_ramdisk/su",
      "/sbin/su",
      "/system/bin/su",
      "/system/xbin/su",
      "/su/bin/su",
      "/data/adb/ksu/bin/su",
      "/data/adb/ap/bin/su"
    )
    return candidates.filter { path ->
      path == "su" || File(path).exists()
    }
  }

  private fun startSessionLocked(): Boolean {
    closeLocked()
    val candidates = findSuCandidates()
    for (candidate in candidates) {
      try {
        val proc = ProcessBuilder(candidate)
          .redirectErrorStream(true)
          .start()
        val w = BufferedWriter(OutputStreamWriter(proc.outputStream))
        val r = BufferedReader(InputStreamReader(proc.inputStream))
        val token = "__TG_INIT_${UUID.randomUUID().toString().replace("-", "")}__"
        w.write("id; echo \"$token:$?\"\n")
        w.flush()

        val sb = StringBuilder()
        var ok = false
        var line = r.readLine()
        while (line != null) {
          if (line.startsWith(token)) {
            ok = sb.toString().contains("uid=0")
            break
          }
          sb.append(line).append('\n')
          line = r.readLine()
        }
        if (ok) {
          process = proc
          writer = w
          reader = r
          suPath = candidate
          return true
        } else {
          proc.destroy()
        }
      } catch (_: Exception) {
        // Try next candidate
      }
    }
    return false
  }

  override suspend fun isRootAvailable(): Boolean = withContext(Dispatchers.IO) {
    mutex.withLock {
      if (process?.isAlive == true && writer != null && reader != null) {
        return@withLock true
      }
      startSessionLocked()
    }
  }

  override suspend fun exec(command: String): ShellResult = withContext(Dispatchers.IO) {
    mutex.withLock {
      try {
        withTimeout(12_000L) {
          if (process?.isAlive != true || writer == null || reader == null) {
            if (!startSessionLocked()) {
              return@withTimeout ShellResult(-1, "", "Root shell unavailable")
            }
          }
          runCommandLocked(command)
        }
      } catch (e: Exception) {
        closeLocked()
        ShellResult(-1, "", e.message ?: "Root command failed")
      }
    }
  }

  private fun runCommandLocked(command: String): ShellResult {
    val w = writer ?: return ShellResult(-1, "", "Shell writer closed")
    val r = reader ?: return ShellResult(-1, "", "Shell reader closed")
    val marker = "__TG_END_${UUID.randomUUID().toString().replace("-", "")}__"
    w.write(command)
    w.write("\necho \"$marker:\$?\"\n")
    w.flush()

    val out = StringBuilder()
    var exitCode = -1
    while (true) {
      val line = r.readLine() ?: break
      if (line.startsWith(marker)) {
        val codeStr = line.substringAfter("$marker:", "-1").trim()
        exitCode = codeStr.toIntOrNull() ?: -1
        break
      }
      out.append(line).append('\n')
    }
    return ShellResult(exitCode, out.toString().trimEnd())
  }

  private fun closeLocked() {
    runCatching { writer?.write("exit\n"); writer?.flush() }
    runCatching { writer?.close() }
    runCatching { reader?.close() }
    runCatching { process?.destroy() }
    writer = null
    reader = null
    process = null
  }

  override fun close() {
    closeLocked()
  }
}
