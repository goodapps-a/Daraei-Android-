package com.example.widget.config

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.widget.model.WidgetThemeStyle

/**
 * Reusable 2x2 visual selector allowing users to pick Light, Dark, Liquid Glass, or System theme
 * whenever adding or reconfiguring any of the 4 Daraei Man home screen widgets.
 */
@Composable
fun WidgetThemeSelector(
    selectedStyle: WidgetThemeStyle,
    onSelectStyle: (WidgetThemeStyle) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.widget_theme_section_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemeStyleOptionCard(
                style = WidgetThemeStyle.LIGHT,
                label = stringResource(R.string.widget_theme_light),
                selected = selectedStyle == WidgetThemeStyle.LIGHT,
                onClick = { onSelectStyle(WidgetThemeStyle.LIGHT) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("widget_theme_light"),
            )
            ThemeStyleOptionCard(
                style = WidgetThemeStyle.DARK,
                label = stringResource(R.string.widget_theme_dark),
                selected = selectedStyle == WidgetThemeStyle.DARK,
                onClick = { onSelectStyle(WidgetThemeStyle.DARK) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("widget_theme_dark"),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemeStyleOptionCard(
                style = WidgetThemeStyle.LIQUID_GLASS,
                label = stringResource(R.string.widget_theme_glass),
                selected = selectedStyle == WidgetThemeStyle.LIQUID_GLASS,
                onClick = { onSelectStyle(WidgetThemeStyle.LIQUID_GLASS) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("widget_theme_liquid_glass"),
            )
            ThemeStyleOptionCard(
                style = WidgetThemeStyle.SYSTEM,
                label = stringResource(R.string.widget_theme_system),
                selected = selectedStyle == WidgetThemeStyle.SYSTEM,
                onClick = { onSelectStyle(WidgetThemeStyle.SYSTEM) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("widget_theme_system"),
            )
        }
    }
}

@Composable
private fun ThemeStyleOptionCard(
    style: WidgetThemeStyle,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    }

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = BorderStroke(width = if (selected) 2.dp else 1.dp, color = borderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemeMiniSwatch(style = style)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Spacer(modifier = Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeMiniSwatch(style: WidgetThemeStyle) {
    val swatchShape = RoundedCornerShape(8.dp)
    when (style) {
        WidgetThemeStyle.LIGHT -> {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(swatchShape)
                    .background(Color(0xFFFFFFFF))
                    .border(1.dp, Color(0xFFCBD5E1), swatchShape)
                    .padding(5.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFF0F172A)),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth(0.65f)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFF10B981)),
                )
            }
        }

        WidgetThemeStyle.DARK -> {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(swatchShape)
                    .background(Color(0xFF13161E))
                    .border(1.dp, Color(0xFF334155), swatchShape)
                    .padding(5.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFFF8FAFC)),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth(0.65f)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFF4ADE80)),
                )
            }
        }

        WidgetThemeStyle.LIQUID_GLASS -> {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(swatchShape)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color(0xFF7DD3FC),
                                Color(0xFFA78BFA),
                                Color(0xFF34D399),
                            ),
                        ),
                    )
                    .padding(2.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0x66FFFFFF))
                        .border(1.dp, Color(0xCCFFFFFF), RoundedCornerShape(6.dp)),
                )
            }
        }

        WidgetThemeStyle.SYSTEM -> {
            Row(
                modifier = Modifier
                    .size(28.dp)
                    .clip(swatchShape)
                    .border(1.dp, Color(0xFF94A3B8), swatchShape),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(Color(0xFFFFFFFF)),
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(Color(0xFF16181D)),
                )
            }
        }
    }
}

/**
 * Shared theme-only configuration screen used by Featured Assets ("ارزهای منتخب") and Portfolio
 * ("سبد دارایی من") widgets when added or reconfigured.
 */
@Composable
fun WidgetThemeOnlyConfigScreen(
    title: String,
    subtitle: String,
    selectedStyle: WidgetThemeStyle,
    onSelectStyle: (WidgetThemeStyle) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )

            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            WidgetThemeSelector(
                selectedStyle = selectedStyle,
                onSelectStyle = onSelectStyle,
            )

            Spacer(modifier = Modifier.weight(1f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("theme_config_cancel"),
                ) {
                    Text(text = stringResource(R.string.config_cancel_button))
                }
                Button(
                    onClick = onConfirm,
                    modifier = Modifier
                        .weight(1.5f)
                        .height(50.dp)
                        .testTag("theme_config_confirm"),
                ) {
                    Text(text = stringResource(R.string.config_confirm_button))
                }
            }
        }
    }
}
