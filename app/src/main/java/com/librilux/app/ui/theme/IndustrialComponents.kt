package com.librilux.app.ui.theme

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.librilux.app.R
import com.librilux.app.data.storage.CoverBitmapCache
import com.librilux.app.domain.model.BookFormat

/**
 * Industrial brand frame for the Librilux logo.
 * Displays the vector logo mark inside an industrial border alongside the brand wordmark.
 */
@Composable
fun LogoPlaceholder(
    modifier: Modifier = Modifier
) {
    val colors = LibriluxTheme.colors
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 28x28dp geometric frame for logo mark
        Box(
            modifier = Modifier
                .size(28.dp)
                .border(1.dp, colors.inkPrimary, RoundedCornerShape(2.dp))
                .background(colors.surface),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(id = R.drawable.ic_librilux_logo),
                contentDescription = "Librilux Logo",
                modifier = Modifier.size(18.dp),
                tint = Color.Unspecified
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = "LIBRILUX",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.inkPrimary
            )
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(colors.accentRed, RoundedCornerShape(1.dp))
            )
        }
    }
}

/**
 * Nothing-inspired dot-matrix decorative divider bar.
 */
@Composable
fun DotMatrixDivider(
    modifier: Modifier = Modifier,
    dotColor: Color = LibriluxTheme.colors.gridLine,
    accentEvery: Int = 0
) {
    val accentColor = LibriluxTheme.colors.accentOrange
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp)
    ) {
        val spacing = 8.dp.toPx()
        val radius = 1.dp.toPx()
        val count = (size.width / spacing).toInt()
        for (i in 0 until count) {
            val c = if (accentEvery > 0 && i % accentEvery == 0) accentColor else dotColor
            drawCircle(
                color = c,
                radius = radius,
                center = Offset(x = i * spacing + radius * 2, y = size.height / 2f)
            )
        }
    }
}

/**
 * Tactile industrial button with sharp 2dp corners and visible 1dp structural border.
 */
@Composable
fun IndustrialButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPrimary: Boolean = false,
    isDestructive: Boolean = false,
    enabled: Boolean = true,
    preserveCase: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
) {
    val colors = LibriluxTheme.colors
    val bgColor = when {
        !enabled -> colors.surface
        isDestructive -> colors.accentRed
        isPrimary -> colors.accentOrange
        else -> colors.surfaceElevated
    }
    val contentColor = when {
        !enabled -> colors.inkMuted.copy(alpha = 0.5f)
        isDestructive -> WarmPaper
        isPrimary -> PitchBlack
        else -> colors.inkPrimary
    }
    val borderColor = when {
        !enabled -> colors.gridLine
        isDestructive -> colors.accentRed
        isPrimary -> colors.accentOrange
        else -> colors.gridLine
    }

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(2.dp))
            .clickable(enabled = enabled, onClick = onClick),
        color = bgColor,
        shape = RoundedCornerShape(2.dp),
        border = BorderStroke(1.dp, borderColor)
    ) {
        Box(
            modifier = Modifier.padding(contentPadding),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (preserveCase) text else text.uppercase(),
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (isPrimary || isDestructive) FontWeight.Bold else FontWeight.Medium
                ),
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Compact monospace technical badge (e.g. `[EPUB]`, `[#1]`, `[DRM]`).
 */
@Composable
fun TechnicalBadge(
    text: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    alert: Boolean = false
) {
    val colors = LibriluxTheme.colors
    val bg = when {
        alert -> colors.accentRed.copy(alpha = 0.18f)
        accent -> colors.accentOrange.copy(alpha = 0.18f)
        else -> colors.surfaceElevated
    }
    val border = when {
        alert -> colors.accentRed
        accent -> colors.accentOrange
        else -> colors.gridLine
    }
    val fg = when {
        alert -> colors.accentRed
        accent -> colors.accentOrange
        else -> colors.inkMuted
    }

    Box(
        modifier = modifier
            .background(bg, RoundedCornerShape(2.dp))
            .border(1.dp, border, RoundedCornerShape(2.dp))
            .padding(horizontal = 5.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                fontSize = 9.sp
            ),
            color = fg
        )
    }
}

/**
 * Thin industrial progress bar with segmented track and International Orange fill by default.
 */
@Composable
fun IndustrialProgressBar(
    progressPercent: Float,
    modifier: Modifier = Modifier,
    height: Dp = 4.dp,
    barColor: Color? = null,
    trackColor: Color? = null
) {
    val colors = LibriluxTheme.colors
    val fraction = (progressPercent / 100f).coerceIn(0f, 1f)
    val resolvedTrackColor = trackColor ?: colors.gridLine
    val resolvedBarColor = barColor ?: if (fraction >= 0.995f) PhosphorGreen else colors.accentOrange

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(resolvedTrackColor)
    ) {
        if (fraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .background(resolvedBarColor)
            )
        }
    }
}

/**
 * Book cover view that loads `coverUri` via [CoverBitmapCache] or renders a Teenage Engineering
 * inspired typographic technical cover if no embedded cover image is present.
 */
@Composable
fun BookCoverThumbnail(
    coverUri: String?,
    title: String,
    author: String,
    format: BookFormat,
    seriesBadge: String?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val colors = LibriluxTheme.colors
    var bitmap by remember(coverUri) { mutableStateOf(CoverBitmapCache.getCached(coverUri)) }

    LaunchedEffect(coverUri) {
        if (bitmap == null && !coverUri.isNullOrBlank()) {
            bitmap = CoverBitmapCache.loadBitmap(context, coverUri)
        }
    }

    Box(
        modifier = modifier
            .background(colors.surfaceElevated)
            .border(1.dp, colors.gridLine)
    ) {
        val loadedBitmap = bitmap
        if (loadedBitmap != null) {
            Image(
                bitmap = loadedBitmap.asImageBitmap(),
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            // Technical typographic cover fallback
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(10.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = format.badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.accentOrange
                    )
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .background(colors.gridLine)
                    )
                }

                Column(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (!seriesBadge.isNullOrBlank()) {
                        Text(
                            text = seriesBadge.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold
                        ),
                        color = colors.inkPrimary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Column {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(colors.gridLine)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = author.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Shared industrial confirmation dialog used for destructive actions across the app.
 */
@Composable
fun IndustrialConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String = "Delete",
    cancelLabel: String = "Cancel",
    isDestructive: Boolean = true,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    previewContent: (@Composable ColumnScope.() -> Unit)? = null
) {
    val colors = LibriluxTheme.colors
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    width = 1.dp,
                    color = if (isDestructive) colors.accentRed else colors.inkPrimary,
                    shape = RoundedCornerShape(2.dp)
                ),
            color = colors.surface,
            shape = RoundedCornerShape(2.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.inkPrimary
                )

                if (previewContent != null) {
                    previewContent()
                }

                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkMuted
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                ) {
                    IndustrialButton(
                        text = cancelLabel,
                        onClick = onDismiss
                    )
                    IndustrialButton(
                        text = confirmLabel,
                        onClick = onConfirm,
                        isDestructive = isDestructive,
                        isPrimary = !isDestructive
                    )
                }
            }
        }
    }
}

