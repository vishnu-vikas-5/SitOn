package com.stillon.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.stillon.app.domain.pipeline.CommitmentPipeline
import com.stillon.app.ui.theme.BurgundyInk
import com.stillon.app.ui.theme.ButterSurface
import com.stillon.app.ui.theme.CoralAccent
import com.stillon.app.ui.theme.SageCanvas
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

fun Modifier.stillOnNeoShadow(
  cornerRadius: Dp = 16.dp,
  offsetDp: Dp = 4.dp,
  shadowColor: Color = BurgundyInk,
): Modifier = drawBehind {
  val offsetPx = offsetDp.toPx()
  val radiusPx = cornerRadius.toPx()
  drawRoundRect(
    color = shadowColor,
    topLeft = Offset(offsetPx, offsetPx),
    size = Size(size.width, size.height),
    cornerRadius = CornerRadius(radiusPx, radiusPx),
  )
}

@Composable
fun StillOnBackground(
  modifier: Modifier = Modifier,
  content: @Composable BoxScope.() -> Unit,
) {
  Box(modifier = modifier.fillMaxSize().background(SageCanvas)) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      val w = size.width
      val h = size.height

      // Soft bottom butter ridge matching web SVG waves
      val ridge1 =
        Path().apply {
          moveTo(-w * 0.05f, h * 0.76f)
          cubicTo(w * 0.2f, h * 0.60f, w * 0.42f, h * 0.85f, w * 0.65f, h * 0.71f)
          cubicTo(w * 0.85f, h * 0.59f, w * 0.94f, h * 0.68f, w * 1.05f, h * 0.54f)
          lineTo(w * 1.05f, h * 1.05f)
          lineTo(-w * 0.05f, h * 1.05f)
          close()
        }
      drawPath(ridge1, color = ButterSurface.copy(alpha = 0.34f))

      val ridge2 =
        Path().apply {
          moveTo(-w * 0.05f, h * 0.85f)
          cubicTo(w * 0.22f, h * 0.73f, w * 0.45f, h * 0.92f, w * 0.70f, h * 0.79f)
          cubicTo(w * 0.88f, h * 0.70f, w * 0.95f, h * 0.76f, w * 1.05f, h * 0.66f)
          lineTo(w * 1.05f, h * 1.05f)
          lineTo(-w * 0.05f, h * 1.05f)
          close()
        }
      drawPath(ridge2, color = ButterSurface.copy(alpha = 0.42f))

      // Dashed route contour + coral endpoint pin
      val dash =
        Path().apply {
          moveTo(w * 0.08f, h * 0.80f)
          cubicTo(w * 0.26f, h * 0.65f, w * 0.46f, h * 0.68f, w * 0.62f, h * 0.52f)
        }
      drawPath(
        path = dash,
        color = CoralAccent.copy(alpha = 0.34f),
        style = Stroke(width = 4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 12f))),
      )
      drawCircle(
        color = BurgundyInk.copy(alpha = 0.25f),
        radius = 8f,
        center = Offset(w * 0.08f, h * 0.80f),
        style = Stroke(width = 3f),
      )
      drawCircle(
        color = CoralAccent.copy(alpha = 0.42f),
        radius = 9f,
        center = Offset(w * 0.62f, h * 0.52f),
      )
    }
    content()
  }
}

@Composable
fun StillOnDateTimePickerDialog(
  initialDateIso: String?,
  initialTime24: String?,
  onDismiss: () -> Unit,
  onConfirm: (dateIso: String, time24: String) -> Unit,
  onClear: () -> Unit,
) {
  val today = remember { LocalDate.now() }
  val parsedInitialDate = remember(initialDateIso) {
    initialDateIso?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
  }
  var selectedDate by remember { mutableStateOf(parsedInitialDate ?: today) }
  var visibleMonth by remember { mutableStateOf(YearMonth.from(parsedInitialDate ?: today)) }
  var stage by remember { mutableStateOf("date") } // "date" -> "clock"
  var clockMode by remember { mutableStateOf("hour") } // "hour" -> "minute"

  val initH = remember(initialTime24) {
    initialTime24?.split(":")?.getOrNull(0)?.toIntOrNull() ?: 10
  }
  val initM = remember(initialTime24) {
    initialTime24?.split(":")?.getOrNull(1)?.toIntOrNull() ?: 0
  }
  var ampm by remember { mutableStateOf(if (initH >= 12) "PM" else "AM") }
  var hour12 by remember { mutableIntStateOf(if (initH % 12 == 0) 12 else initH % 12) }
  var minute by remember { mutableIntStateOf(initM.coerceIn(0, 59)) }

  Dialog(onDismissRequest = onDismiss) {
    Surface(
      modifier =
        Modifier.fillMaxWidth()
          .stillOnNeoShadow(cornerRadius = 18.dp, offsetDp = 5.dp)
          .border(2.dp, BurgundyInk, RoundedCornerShape(18.dp)),
      color = SageCanvas,
      shape = RoundedCornerShape(18.dp),
    ) {
      Column {
        // Butter Header
        Column(
          modifier =
            Modifier.fillMaxWidth()
              .background(ButterSurface)
              .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column {
              Text(
                text = if (stage == "date") "Select Date" else "Select Time",
                style = MaterialTheme.typography.titleMedium,
                color = BurgundyInk,
              )
              Text(
                text =
                  if (stage == "date") "Step 1 of 2 • Choose date to open clock"
                  else "Step 2 of 2 • ${if (clockMode == "hour") "Pick hour" else "Pick minute"}",
                style = MaterialTheme.typography.bodySmall,
                color = BurgundyInk.copy(alpha = 0.78f),
              )
            }
            OutlinedButton(
              onClick = onDismiss,
              border = BorderStroke(1.5.dp, BurgundyInk),
              colors = ButtonDefaults.outlinedButtonColors(containerColor = SageCanvas, contentColor = BurgundyInk),
            ) {
              Text("Close")
            }
          }
        }

        Box(modifier = Modifier.fillMaxWidth().height(1.5.dp).background(BurgundyInk))

        Column(
          modifier = Modifier.fillMaxWidth().padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          if (stage == "date") {
            val monthFmt = remember { DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ROOT) }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              OutlinedButton(
                onClick = { visibleMonth = visibleMonth.minusMonths(1) },
                border = BorderStroke(1.5.dp, BurgundyInk),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = ButterSurface, contentColor = BurgundyInk),
              ) { Text("←") }
              Text(
                text = visibleMonth.format(monthFmt),
                style = MaterialTheme.typography.titleMedium,
                color = BurgundyInk,
              )
              OutlinedButton(
                onClick = { visibleMonth = visibleMonth.plusMonths(1) },
                border = BorderStroke(1.5.dp, BurgundyInk),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = ButterSurface, contentColor = BurgundyInk),
              ) { Text("→") }
            }

            Row(modifier = Modifier.fillMaxWidth()) {
              listOf("S", "M", "T", "W", "T", "F", "S").forEach { d ->
                Text(
                  text = d,
                  modifier = Modifier.weight(1f),
                  textAlign = TextAlign.Center,
                  style = MaterialTheme.typography.labelSmall,
                  color = BurgundyInk.copy(alpha = 0.75f),
                )
              }
            }

            val firstOfMonth = visibleMonth.atDay(1)
            val startOffset = firstOfMonth.dayOfWeek.value % 7
            val gridStart = firstOfMonth.minusDays(startOffset.toLong())

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
              for (week in 0 until 6) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                  for (dow in 0 until 7) {
                    val cellDate = gridStart.plusDays((week * 7 + dow).toLong())
                    val inMonth = cellDate.month == visibleMonth.month
                    val isSelected = cellDate == selectedDate
                    val isToday = cellDate == today
                    val bg =
                      when {
                        isSelected -> BurgundyInk
                        inMonth -> ButterSurface
                        else -> SageCanvas
                      }
                    val fg = if (isSelected) ButterSurface else BurgundyInk.copy(alpha = if (inMonth) 1f else 0.45f)
                    val borderStroke =
                      when {
                        isSelected -> BorderStroke(1.5.dp, CoralAccent)
                        isToday -> BorderStroke(1.5.dp, CoralAccent)
                        else -> BorderStroke(1.dp, BurgundyInk.copy(alpha = if (inMonth) 0.25f else 0.1f))
                      }
                    Surface(
                      modifier = Modifier.weight(1f).height(36.dp).clickable {
                        selectedDate = cellDate
                        stage = "clock"
                        clockMode = "hour"
                      },
                      color = bg,
                      shape = RoundedCornerShape(8.dp),
                      border = borderStroke,
                    ) {
                      Box(contentAlignment = Alignment.Center) {
                        Text(
                          text = cellDate.dayOfMonth.toString(),
                          style = MaterialTheme.typography.labelMedium,
                          color = fg,
                        )
                      }
                    }
                  }
                }
              }
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              OutlinedButton(
                onClick = onClear,
                border = BorderStroke(1.5.dp, BurgundyInk),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = ButterSurface, contentColor = BurgundyInk),
              ) { Text("Clear") }
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                  onClick = {
                    selectedDate = today
                    visibleMonth = YearMonth.from(today)
                    stage = "clock"
                    clockMode = "hour"
                  },
                  border = BorderStroke(1.5.dp, BurgundyInk),
                  colors = ButtonDefaults.outlinedButtonColors(containerColor = ButterSurface, contentColor = BurgundyInk),
                ) { Text("Today") }
                Button(
                  onClick = {
                    stage = "clock"
                    clockMode = "hour"
                  },
                  colors = ButtonDefaults.buttonColors(containerColor = BurgundyInk, contentColor = ButterSurface),
                ) { Text("Clock →") }
              }
            }
          } else {
            // STEP 2: Analog Clock
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              OutlinedButton(
                onClick = { stage = "date" },
                border = BorderStroke(1.5.dp, BurgundyInk),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = ButterSurface, contentColor = BurgundyInk),
              ) { Text("← Date") }
              Surface(
                color = ButterSurface,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, BurgundyInk),
              ) {
                Text(
                  text = CommitmentPipeline.formatDateLabel(selectedDate.toString()),
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                  style = MaterialTheme.typography.labelMedium,
                  color = BurgundyInk,
                )
              }
            }

            Surface(
              color = ButterSurface,
              shape = RoundedCornerShape(14.dp),
              border = BorderStroke(1.5.dp, BurgundyInk),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                  ClockUnitButton(
                    label = hour12.toString().padStart(2, '0'),
                    active = clockMode == "hour",
                    onClick = { clockMode = "hour" },
                  )
                  Text(":", style = MaterialTheme.typography.titleLarge, color = BurgundyInk)
                  ClockUnitButton(
                    label = minute.toString().padStart(2, '0'),
                    active = clockMode == "minute",
                    onClick = { clockMode = "minute" },
                  )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                  AmPmButton(label = "AM", active = ampm == "AM", onClick = { ampm = "AM" })
                  AmPmButton(label = "PM", active = ampm == "PM", onClick = { ampm = "PM" })
                }
              }
            }

            // Analog Dial
            val dialSizeDp = 236.dp
            val dialPx = with(LocalDensity.current) { dialSizeDp.toPx() }
            val radiusPx = dialPx * 0.36f
            val angleDeg = if (clockMode == "hour") (hour12 % 12) * 30f else minute * 6f
            val angleRad = ((angleDeg - 90f) * PI / 180.0).toFloat()

            fun updateFromOffset(pos: Offset) {
              val cx = dialPx / 2f
              val cy = dialPx / 2f
              var deg = (atan2((pos.y - cy).toDouble(), (pos.x - cx).toDouble()) * 180.0 / PI + 90.0)
              if (deg < 0) deg += 360.0
              if (clockMode == "hour") {
                val h = (deg / 30.0).roundToInt() % 12
                hour12 = if (h == 0) 12 else h
              } else {
                minute = (deg / 6.0).roundToInt() % 60
              }
            }

            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
              Box(
                modifier =
                  Modifier.size(dialSizeDp)
                    .stillOnNeoShadow(cornerRadius = 120.dp, offsetDp = 4.dp)
                    .clip(CircleShape)
                    .background(ButterSurface)
                    .border(2.dp, BurgundyInk, CircleShape)
                    .pointerInput(clockMode) {
                      detectTapGestures { offset ->
                        updateFromOffset(offset)
                        if (clockMode == "hour") clockMode = "minute"
                      }
                    }
                    .pointerInput(clockMode) {
                      detectDragGestures(
                        onDragEnd = {
                          if (clockMode == "hour") clockMode = "minute"
                        },
                      ) { change, _ ->
                        change.consume()
                        updateFromOffset(change.position)
                      }
                    },
              ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                  val cx = size.width / 2f
                  val cy = size.height / 2f
                  val tipX = cx + radiusPx * cos(angleRad)
                  val tipY = cy + radiusPx * sin(angleRad)

                  drawLine(
                    color = BurgundyInk,
                    start = Offset(cx, cy),
                    end = Offset(tipX, tipY),
                    strokeWidth = 6f,
                    cap = StrokeCap.Round,
                  )
                  drawCircle(
                    color = SageCanvas.copy(alpha = 0.7f),
                    radius = 34f,
                    center = Offset(tipX, tipY),
                  )
                  drawCircle(
                    color = CoralAccent,
                    radius = 34f,
                    center = Offset(tipX, tipY),
                    style = Stroke(width = 4f),
                  )
                  drawCircle(color = CoralAccent, radius = 10f, center = Offset(cx, cy))
                  drawCircle(color = BurgundyInk, radius = 10f, center = Offset(cx, cy), style = Stroke(width = 3f))
                }

                for (i in 0 until 12) {
                  val value = if (clockMode == "hour") (if (i == 0) 12 else i) else i * 5
                  val rad = ((i * 30.0 - 90.0) * PI / 180.0).toFloat()
                  val nx = (dialPx / 2f + radiusPx * cos(rad)).roundToInt()
                  val ny = (dialPx / 2f + radiusPx * sin(rad)).roundToInt()
                  val selected = if (clockMode == "hour") value == hour12 else value == minute
                  val halfBox = with(LocalDensity.current) { 18.dp.roundToPx() }
                  Box(
                    modifier =
                      Modifier.offset { IntOffset(nx - halfBox, ny - halfBox) }
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(if (selected) BurgundyInk else Color.Transparent),
                    contentAlignment = Alignment.Center,
                  ) {
                    Text(
                      text = if (clockMode == "hour") value.toString() else value.toString().padStart(2, '0'),
                      style = MaterialTheme.typography.labelLarge,
                      color = if (selected) ButterSurface else BurgundyInk,
                    )
                  }
                }
              }
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              OutlinedButton(
                onClick = onClear,
                border = BorderStroke(1.5.dp, BurgundyInk),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = ButterSurface, contentColor = BurgundyInk),
              ) { Text("Clear") }
              Button(
                onClick = {
                  var h24 = hour12 % 12
                  if (ampm == "PM") h24 += 12
                  val time24 = "${h24.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}"
                  onConfirm(selectedDate.toString(), time24)
                },
                colors = ButtonDefaults.buttonColors(containerColor = BurgundyInk, contentColor = ButterSurface),
              ) { Text("Set Time") }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ClockUnitButton(label: String, active: Boolean, onClick: () -> Unit) {
  Surface(
    modifier = Modifier.clickable(onClick = onClick),
    color = if (active) BurgundyInk else SageCanvas,
    shape = RoundedCornerShape(10.dp),
    border = BorderStroke(1.5.dp, BurgundyInk),
  ) {
    Text(
      text = label,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
      style = MaterialTheme.typography.titleLarge,
      color = if (active) ButterSurface else BurgundyInk,
    )
  }
}

@Composable
private fun AmPmButton(label: String, active: Boolean, onClick: () -> Unit) {
  Surface(
    modifier = Modifier.clickable(onClick = onClick),
    color = if (active) BurgundyInk else SageCanvas,
    shape = RoundedCornerShape(8.dp),
    border = BorderStroke(1.5.dp, BurgundyInk),
  ) {
    Text(
      text = label,
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
      style = MaterialTheme.typography.labelMedium,
      color = if (active) ButterSurface else BurgundyInk,
    )
  }
}
