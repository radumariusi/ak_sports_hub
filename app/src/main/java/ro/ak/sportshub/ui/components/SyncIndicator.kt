package ro.ak.sportshub.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import ro.ak.sportshub.core.common.LoadFormat
import ro.ak.sportshub.core.common.LoadProgress
import ro.ak.sportshub.core.common.LoadTask
import ro.ak.sportshub.ui.appContainer
import ro.ak.sportshub.ui.theme.AkColors
import ro.ak.sportshub.ui.theme.AkFonts

/**
 * Indicator vizual de sincronizare și căutare pe ecranul principal (HomeScreen).
 *
 * Afișează starea pe viu a descărcării playlisturilor, a actualizării programului EPG și a căutării
 * surselor de transmisie pentru meciuri. Include o bară de progres determinată (când procentul e cunoscut)
 * sau un puls chihlimbar animat (pentru operațiuni în flux).
 *
 * Navigare Android TV: Include obligatoriu [Modifier.focusProperties] cu `canFocus = false` pentru a nu
 * intercepta sau bloca navigarea cu D-pad între meniul de sus și conținutul secțiunilor.
 */
@Composable
fun SyncIndicator(
    modifier: Modifier = Modifier,
    loads: LoadProgress = appContainer().loads,
) {
    val tasks by loads.tasks.collectAsStateWithLifecycle()
    var hadTasks by remember { mutableStateOf(false) }
    var showCompleted by remember { mutableStateOf(false) }

    if (tasks.isNotEmpty()) {
        hadTasks = true
    }

    LaunchedEffect(tasks.isEmpty()) {
        if (tasks.isEmpty() && hadTasks) {
            showCompleted = true
            delay(3000)
            showCompleted = false
            hadTasks = false
        }
    }

    val isVisible = tasks.isNotEmpty() || showCompleted

    AnimatedVisibility(
        visible = isVisible,
        enter = fadeIn(animationSpec = tween(250)) + expandVertically(animationSpec = tween(250)),
        exit = fadeOut(animationSpec = tween(350)) + shrinkVertically(animationSpec = tween(350)),
        modifier = modifier
            .focusProperties { canFocus = false }
            .focusable(false),
    ) {
        val infiniteTransition = rememberInfiniteTransition(label = "syncPulse")
        val pulseAlpha by infiniteTransition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(750, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "pulseAlpha",
        )

        val (title, detail, fraction) = remember(tasks, showCompleted) {
            when {
                tasks.isNotEmpty() -> resolveSyncInfo(tasks)
                showCompleted -> SyncInfo(
                    title = "Sincronizare finalizată",
                    detail = "Toate sursele și datele TV sunt actualizate",
                    fraction = 1.0f,
                )
                else -> SyncInfo("", "", null)
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, bottom = 2.dp)
                .focusProperties { canFocus = false }
                .focusable(false)
                .background(AkColors.Panel, RoundedCornerShape(8.dp))
                .border(1.dp, Color(0xFF1E2631), RoundedCornerShape(8.dp))
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusProperties { canFocus = false }
                    .focusable(false),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusProperties { canFocus = false }
                        .focusable(false),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Bulină de stare / indicator activ
                    val dotColor = if (showCompleted && tasks.isEmpty()) {
                        Color(0xFF4CAF50)
                    } else {
                        AkColors.Accent.copy(alpha = pulseAlpha)
                    }
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                    Spacer(Modifier.width(10.dp))

                    // Titlu principal explicit în limba română
                    Text(
                        text = title,
                        fontSize = 15.sp,
                        fontFamily = AkFonts.Condensed,
                        fontWeight = FontWeight.SemiBold,
                        color = if (showCompleted && tasks.isEmpty()) AkColors.Accent else AkColors.Text,
                    )

                    // Detaliu / Progres descriptiv
                    if (detail.isNotBlank()) {
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = detail,
                            fontSize = 13.sp,
                            fontFamily = AkFonts.Body,
                            color = AkColors.TextDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }

                    Spacer(Modifier.weight(1f))

                    // Indicator număr operațiuni simultane
                    if (tasks.size > 1) {
                        Box(
                            modifier = Modifier
                                .background(Color(0x33FFB547), RoundedCornerShape(4.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "+${tasks.size - 1} în fundal",
                                fontSize = 11.sp,
                                fontFamily = AkFonts.Condensed,
                                fontWeight = FontWeight.Medium,
                                color = AkColors.Accent,
                            )
                        }
                    }
                }

                // Bară de progres subțire (determinată sau nedeterminată)
                if (fraction != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color(0x33FFB547)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction.coerceIn(0.02f, 1f))
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(if (showCompleted && tasks.isEmpty()) Color(0xFF4CAF50) else AkColors.Accent),
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color(0x22FFB547)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(AkColors.Accent.copy(alpha = pulseAlpha)),
                        )
                    }
                }
            }
        }
    }
}

internal data class SyncInfo(
    val title: String,
    val detail: String,
    val fraction: Float?,
)

internal fun resolveSyncInfo(tasks: List<LoadTask>): SyncInfo {
    // Prioritizăm conform etapelor de sincronizare: căutare surse meciuri -> EPG -> playlist -> altele
    val sourceTask = tasks.firstOrNull { it.key.startsWith("sports-sources") }
    val epgTask = tasks.firstOrNull { it.key.startsWith("epg") }
    val playlistTask = tasks.firstOrNull { it.key.startsWith("playlist") }
    val sportsTask = tasks.firstOrNull { it.key.startsWith("sports") }
    val activeTask = sourceTask ?: epgTask ?: playlistTask ?: sportsTask ?: tasks.first()

    val title = when {
        activeTask.key.startsWith("sports-sources") -> "Căutare surse de transmisie pentru meciuri..."
        activeTask.key.startsWith("epg") -> "Se actualizează programul TV (EPG)..."
        activeTask.key.startsWith("playlist") -> "Se descarcă playlistul..."
        activeTask.key.startsWith("sports") -> "Căutare surse de transmisie pentru meciuri..."
        activeTask.phase.isNotBlank() -> activeTask.phase
        else -> activeTask.title
    }

    val fraction = tasks.mapNotNull { it.fraction }.firstOrNull()

    val detail = buildString {
        if (activeTask.title.isNotBlank() && !activeTask.title.startsWith("Program") && !activeTask.title.startsWith("Surse")) {
            append(activeTask.title)
        }
        if (activeTask.phase.isNotBlank() && activeTask.phase != title) {
            if (isNotEmpty()) append(" · ")
            append(activeTask.phase)
        }
        if (fraction != null) {
            val pct = (fraction * 100).toInt()
            if (isNotEmpty()) append(" ")
            append("($pct%)")
        } else if (activeTask.bytes > 0 || activeTask.totalBytes > 0) {
            if (isNotEmpty()) append(" · ")
            append(LoadFormat.bytes(activeTask.bytes, activeTask.totalBytes))
        }
        if (activeTask.counts.isNotEmpty()) {
            val countsText = activeTask.counts.joinToString(", ") { (label, value) ->
                "${LoadFormat.count(value)} $label"
            }
            if (isNotEmpty()) append(" · ")
            append(countsText)
        }
    }

    return SyncInfo(title = title, detail = detail, fraction = fraction)
}
