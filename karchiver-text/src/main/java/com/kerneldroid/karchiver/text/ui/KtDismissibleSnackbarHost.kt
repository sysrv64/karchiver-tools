package com.kerneldroid.karchiver.text.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.materialkolor.ktx.from
import com.materialkolor.ktx.harmonizeWithPrimary
import com.materialkolor.ktx.toneColor
import com.materialkolor.palettes.TonalPalette

internal enum class KtSnackbarTone {
    DEFAULT,
    SUCCESS,
    ERROR
}

internal class KtSnackbarVisuals(
    override val message: String,
    val tone: KtSnackbarTone = KtSnackbarTone.DEFAULT,
    override val actionLabel: String? = null,
    override val withDismissAction: Boolean = false,
    override val duration: SnackbarDuration = SnackbarDuration.Short
) : SnackbarVisuals

internal data class HarmonizedSnackbarColors(
    val container: Color,
    val content: Color,
    val accent: Color
)

private val SemanticSuccessSeed = Color(0xFF2E7D32)
private val SemanticErrorSeed = Color(0xFFB3261E)

/**
 * Derives palette-harmonized green/red tonal surfaces from the active Material 3 [ColorScheme]
 * using HCT hue harmonization toward `primary` so semantic notifications match the current theme
 * while preserving clear green/red accents.
 */
internal fun harmonizedSnackbarColors(
    colorScheme: ColorScheme,
    tone: KtSnackbarTone
): HarmonizedSnackbarColors? {
    val seed = when (tone) {
        KtSnackbarTone.DEFAULT -> return null
        KtSnackbarTone.SUCCESS -> SemanticSuccessSeed
        KtSnackbarTone.ERROR -> SemanticErrorSeed
    }
    val isDark = colorScheme.surface.luminance() < 0.5f
    val harmonized = colorScheme.harmonizeWithPrimary(seed)
    val palette = TonalPalette.from(harmonized)
    return if (isDark) {
        HarmonizedSnackbarColors(
            container = palette.toneColor(26),
            content = palette.toneColor(94),
            accent = palette.toneColor(80)
        )
    } else {
        HarmonizedSnackbarColors(
            container = palette.toneColor(90),
            content = palette.toneColor(12),
            accent = palette.toneColor(38)
        )
    }
}

internal suspend fun SnackbarHostState.showTonedSnackbar(
    message: String,
    tone: KtSnackbarTone = KtSnackbarTone.DEFAULT,
    actionLabel: String? = null,
    duration: SnackbarDuration = SnackbarDuration.Short
): SnackbarResult {
    currentSnackbarData?.dismiss()
    return showSnackbar(
        KtSnackbarVisuals(
            message = message,
            tone = tone,
            actionLabel = actionLabel,
            duration = duration
        )
    )
}

@Composable
internal fun KtDismissibleSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val colorScheme = MaterialTheme.colorScheme
    SnackbarHost(
        hostState = hostState,
        modifier = modifier,
    ) { snackbarData ->
        key(snackbarData) {
            val dismissState = rememberSwipeToDismissBoxState()
            LaunchedEffect(dismissState.currentValue) {
                if (dismissState.currentValue != SwipeToDismissBoxValue.Settled) {
                    haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
                    snackbarData.dismiss()
                }
            }
            val visuals = snackbarData.visuals
            val tone = (visuals as? KtSnackbarVisuals)?.tone ?: KtSnackbarTone.DEFAULT
            val tonedColors = remember(colorScheme, tone) {
                harmonizedSnackbarColors(colorScheme, tone)
            }
            SwipeToDismissBox(
                state = dismissState,
                enableDismissFromStartToEnd = true,
                enableDismissFromEndToStart = true,
                backgroundContent = {},
            ) {
                val dragProgress = if (dismissState.targetValue != SwipeToDismissBoxValue.Settled) {
                    dismissState.progress.coerceIn(0f, 1f)
                } else {
                    0f
                }
                Box(
                    modifier = Modifier.graphicsLayer {
                        alpha = (1f - dragProgress * 0.75f).coerceIn(0.2f, 1f)
                        val s = 1f - dragProgress * 0.04f
                        scaleX = s
                        scaleY = s
                    }
                ) {
                    if (tonedColors != null) {
                        val statusIcon = when (tone) {
                            KtSnackbarTone.SUCCESS -> KtIcons.CheckCircle
                            KtSnackbarTone.ERROR -> KtIcons.ErrorOutline
                            KtSnackbarTone.DEFAULT -> null
                        }
                        Snackbar(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            shape = RoundedCornerShape(16.dp),
                            containerColor = tonedColors.container,
                            contentColor = tonedColors.content,
                            actionContentColor = tonedColors.accent,
                            action = visuals.actionLabel?.let { label ->
                                {
                                    TextButton(onClick = { snackbarData.performAction() }) {
                                        Text(label, color = tonedColors.accent)
                                    }
                                }
                            }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (statusIcon != null) {
                                    Icon(
                                        imageVector = statusIcon,
                                        contentDescription = null,
                                        tint = tonedColors.accent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Text(
                                    text = visuals.message,
                                    color = tonedColors.content
                                )
                            }
                        }
                    } else {
                        Snackbar(
                            snackbarData = snackbarData,
                            shape = RoundedCornerShape(16.dp),
                            containerColor = SnackbarDefaults.color,
                            contentColor = SnackbarDefaults.contentColor
                        )
                    }
                }
            }
        }
    }
}
