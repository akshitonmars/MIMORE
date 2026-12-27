package com.mimore.app.web.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.NorthEastArrowIcon
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily
import com.mimore.app.web.WebAnswerResponse

@Composable
fun MimoreLiveInfoCard(
    answer: WebAnswerResponse,
    onOpenUrl: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (answer.cardType == "weather" && answer.weather != null) {
        MimoreWeatherCard(
            answer = answer,
            onOpenForecast = {
                val target = answer.searchUrl.ifBlank { "https://open-meteo.com/" }
                onOpenUrl(target)
            },
            onDismiss = onDismiss,
            modifier = modifier,
        )
    } else {
        MimoreWebAnswerCard(
            answer = answer,
            onOpenUrl = onOpenUrl,
            onDismiss = onDismiss,
            modifier = modifier,
        )
    }
}

@Composable
fun MimoreWeatherCard(
    answer: WebAnswerResponse,
    onOpenForecast: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    val w = answer.weather ?: return

    Surface(
        color = p.surface,
        shape = RoundedCornerShape(MimoreSpacing.cardRadius),
        border = BorderStroke(0.8.dp, p.hairline),
        shadowElevation = if (p.isDark) 0.dp else 2.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = w.locationName.ifBlank { "Weather" },
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = p.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = w.condition,
                        style = MaterialTheme.typography.bodySmall,
                        color = p.secondaryText,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    MimoreCloseIcon(tint = p.mutedText, size = 12.dp)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${w.tempC}°",
                    fontFamily = NewsreaderFontFamily,
                    fontSize = 46.sp,
                    lineHeight = 46.sp,
                    fontWeight = FontWeight.Medium,
                    color = p.primaryText,
                )
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = "Feels like ${w.feelsLikeC}°C · Rain ${w.rainProb}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = p.secondaryText,
                    )
                    Text(
                        text = "Humidity ${w.humidity}% · Wind ${w.windKmh} km/h",
                        style = MaterialTheme.typography.labelSmall,
                        color = p.mutedText,
                    )
                }
            }

            if (w.hourlySummary.isNotBlank()) {
                HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = w.hourlySummary,
                        style = MaterialTheme.typography.labelSmall,
                        color = p.secondaryText,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Surface(
                        color = p.elevatedSurface,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(0.7.dp, p.hairline),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onOpenForecast),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "Open forecast",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = p.primaryText,
                            )
                            NorthEastArrowIcon(tint = p.secondaryText, size = 10.dp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MimoreWebAnswerCard(
    answer: WebAnswerResponse,
    onOpenUrl: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette

    Surface(
        color = p.surface,
        shape = RoundedCornerShape(MimoreSpacing.cardRadius),
        border = BorderStroke(0.8.dp, p.hairline),
        shadowElevation = if (p.isDark) 0.dp else 2.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (answer.query.isNotBlank()) answer.query else "Web answer",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = p.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    MimoreCloseIcon(tint = p.mutedText, size = 12.dp)
                }
            }

            Text(
                text = answer.summary,
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                color = p.primaryText,
            )

            if (answer.sources.isNotEmpty() || answer.searchUrl.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    answer.sources.forEach { src ->
                        Surface(
                            color = p.elevatedSurface,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(0.7.dp, p.hairline),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { onOpenUrl(src.url) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = src.domain.ifBlank { src.title.take(18) },
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                    color = p.primaryText,
                                    maxLines = 1,
                                )
                                NorthEastArrowIcon(tint = p.mutedText, size = 10.dp)
                            }
                        }
                    }

                    if (answer.sources.isEmpty() && answer.searchUrl.isNotBlank()) {
                        Surface(
                            color = p.elevatedSurface,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(0.7.dp, p.hairline),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { onOpenUrl(answer.searchUrl) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "Open in Browser",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                    color = p.primaryText,
                                )
                                NorthEastArrowIcon(tint = p.mutedText, size = 10.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}
