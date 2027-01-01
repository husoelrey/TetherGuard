package dev.husoelrey.tetherguard.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.husoelrey.tetherguard.model.SpeedFormat
import dev.husoelrey.tetherguard.model.SpeedUnit
import java.util.Locale
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Logarithmic slider mapping so low speeds (128 KB/s - 2500 KB/s) have fine precision
 * while still reaching 200 Mbps (25,000 KB/s) smoothly.
 */
private fun kbpsToSlider(kbps: Int): Float {
  val clamped = kbps.coerceIn(SpeedFormat.MIN_LIMIT_KBPS, SpeedFormat.MAX_LIMIT_KBPS)
  val minLog = ln(SpeedFormat.MIN_LIMIT_KBPS.toDouble())
  val maxLog = ln(SpeedFormat.MAX_LIMIT_KBPS.toDouble())
  return ((ln(clamped.toDouble()) - minLog) / (maxLog - minLog)).toFloat().coerceIn(0f, 1f)
}

private fun sliderToKbps(fraction: Float): Int {
  val minLog = ln(SpeedFormat.MIN_LIMIT_KBPS.toDouble())
  val maxLog = ln(SpeedFormat.MAX_LIMIT_KBPS.toDouble())
  val raw = exp(minLog + fraction.coerceIn(0f, 1f) * (maxLog - minLog)).roundToInt()
  return when {
    raw < 100 -> (raw / 8) * 8
    raw < 1000 -> (raw / 25) * 25
    else -> (raw / 125) * 125
  }.coerceIn(SpeedFormat.MIN_LIMIT_KBPS, SpeedFormat.MAX_LIMIT_KBPS)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpeedLimitCard(
  title: String,
  subtitle: String,
  enabled: Boolean,
  limitKbps: Int,
  unit: SpeedUnit,
  masterEnabled: Boolean = true,
  inactiveHint: String? = null,
  effectiveWarning: String? = null,
  onToggle: (Boolean) -> Unit,
  onLimitChange: (Int) -> Unit,
  onUnitToggle: () -> Unit,
  modifier: Modifier = Modifier
) {
  val focus = LocalFocusManager.current
  var sliderPos by remember(limitKbps) { mutableFloatStateOf(kbpsToSlider(limitKbps.coerceAtLeast(SpeedFormat.MIN_LIMIT_KBPS))) }
  var previewKbps by remember(limitKbps) { mutableStateOf(limitKbps.coerceAtLeast(SpeedFormat.MIN_LIMIT_KBPS)) }
  var manualInput by remember(limitKbps, unit) {
    mutableStateOf(
      when (unit) {
        SpeedUnit.KBPS -> previewKbps.toString()
        SpeedUnit.MBPS -> String.format(Locale.US, "%.1f", SpeedFormat.kbpsToMbps(previewKbps)).removeSuffix(".0")
      }
    )
  }

  LaunchedEffect(limitKbps, unit) {
    val safe = limitKbps.coerceAtLeast(SpeedFormat.MIN_LIMIT_KBPS)
    previewKbps = safe
    sliderPos = kbpsToSlider(safe)
    manualInput = when (unit) {
      SpeedUnit.KBPS -> safe.toString()
      SpeedUnit.MBPS -> String.format(Locale.US, "%.1f", SpeedFormat.kbpsToMbps(safe)).removeSuffix(".0")
    }
  }

  fun commitManualInput() {
    val parsed = manualInput.replace(",", ".").toDoubleOrNull() ?: return
    val newKbps = when (unit) {
      SpeedUnit.KBPS -> parsed.roundToInt()
      SpeedUnit.MBPS -> SpeedFormat.mbpsToKbps(parsed)
    }.coerceIn(SpeedFormat.MIN_LIMIT_KBPS, SpeedFormat.MAX_LIMIT_KBPS)
    previewKbps = newKbps
    sliderPos = kbpsToSlider(newKbps)
    onLimitChange(newKbps)
    focus.clearFocus()
  }

  val presetsKbps = listOf(625, 1250, 2500, 6250) // 5, 10, 20, 50 Mbps

  Card(
    modifier = modifier.fillMaxWidth(),
    shape = RoundedCornerShape(22.dp),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceContainer
    )
  ) {
    Column(modifier = Modifier.padding(16.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
          )
          Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
        }
        Spacer(Modifier.width(8.dp))
        Switch(
          checked = enabled,
          enabled = masterEnabled,
          onCheckedChange = onToggle
        )
      }

      if (!enabled && !inactiveHint.isNullOrBlank()) {
        Spacer(Modifier.height(6.dp))
        Text(
          text = inactiveHint,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.primary
        )
      }

      if (enabled) {
        Spacer(Modifier.height(10.dp))
        if (!effectiveWarning.isNullOrBlank()) {
          androidx.compose.material3.Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier
              .fillMaxWidth()
              .padding(bottom = 8.dp)
          ) {
            Text(
              text = effectiveWarning,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSecondaryContainer,
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
            )
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          Text(
            text = SpeedFormat.formatLimit(previewKbps, unit),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = if (masterEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
          )
          TextButton(onClick = onUnitToggle) {
            val alt = if (unit == SpeedUnit.MBPS) "${previewKbps} KB/s" else SpeedFormat.formatLimit(previewKbps, SpeedUnit.MBPS)
            Text("Switch ($alt)")
          }
        }

        Slider(
          value = sliderPos,
          enabled = masterEnabled,
          onValueChange = { pos ->
            sliderPos = pos
            val k = sliderToKbps(pos)
            previewKbps = k
            manualInput = when (unit) {
              SpeedUnit.KBPS -> k.toString()
              SpeedUnit.MBPS -> String.format(Locale.US, "%.1f", SpeedFormat.kbpsToMbps(k)).removeSuffix(".0")
            }
          },
          onValueChangeFinished = {
            onLimitChange(previewKbps)
          }
        )

        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
          for (p in presetsKbps) {
            FilterChip(
              selected = previewKbps == p,
              enabled = masterEnabled,
              onClick = {
                previewKbps = p
                sliderPos = kbpsToSlider(p)
                onLimitChange(p)
              },
              label = { Text(SpeedFormat.formatLimit(p, unit)) }
            )
          }
        }

        Spacer(Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically
        ) {
          OutlinedTextField(
            value = manualInput,
            onValueChange = { manualInput = it.filter { c -> c.isDigit() || c == '.' || c == ',' } },
            enabled = masterEnabled,
            singleLine = true,
            label = { Text("Exact limit (${unit.suffix})") },
            keyboardOptions = KeyboardOptions(
              keyboardType = KeyboardType.Decimal,
              imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(onDone = { commitManualInput() }),
            modifier = Modifier.weight(1f)
          )
          Spacer(Modifier.width(8.dp))
          TextButton(
            enabled = masterEnabled,
            onClick = { commitManualInput() }
          ) {
            Text("Apply")
          }
        }
      }
    }
  }
}
