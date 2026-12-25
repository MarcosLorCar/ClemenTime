package com.marcoslorcar.clementime.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.marcoslorcar.clementime.R
import com.marcoslorcar.clementime.ui.theme.getThemeColorScheme
import com.marcoslorcar.clementime.utils.fadingEdges

internal fun resolveThemePreviewDarkMode(
    themeMode: String,
    systemIsDark: Boolean,
): Boolean =
    when (themeMode) {
        "dark" -> true
        "light" -> false
        else -> systemIsDark
    }

internal fun shouldUseDynamicThemePreview(
    themeId: String,
    isInspectionMode: Boolean,
    sdkInt: Int,
): Boolean = themeId == "clementine" && !isInspectionMode && sdkInt >= Build.VERSION_CODES.S

@Composable
fun ThemePickerCarousel(
    themeMode: String,
    selectedTheme: String,
    onThemeSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val systemIsDark = isSystemInDarkTheme()
    val isPreviewDark = resolveThemePreviewDarkMode(themeMode, systemIsDark)
    val isInspection = LocalInspectionMode.current

    val themes =
        listOf(
            "clementine" to stringResource(R.string.theme_clementine),
            "blueberry" to stringResource(R.string.theme_blueberry),
            "matcha" to stringResource(R.string.theme_matcha),
            "espresso" to stringResource(R.string.theme_espresso),
            "grape" to stringResource(R.string.theme_grape),
        )

    val themeListState = rememberLazyListState()
    LazyRow(
        state = themeListState,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(horizontal = 4.dp),
        modifier = modifier.fillMaxWidth().fadingEdges(themeListState, horizontal = true),
    ) {
        items(themes) { (id, name) ->
            val previewColorScheme =
                if (
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        shouldUseDynamicThemePreview(id, isInspection, Build.VERSION.SDK_INT)
                ) {
                    if (isPreviewDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                } else {
                    getThemeColorScheme(id, isPreviewDark)
                }

            AppSkeletonPreview(
                name = name,
                colorScheme = previewColorScheme,
                isSelected = selectedTheme == id,
                onClick = { onThemeSelected(id) },
            )
        }
    }
}

@Composable
fun AppSkeletonPreview(
    name: String,
    colorScheme: ColorScheme,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    MaterialTheme(colorScheme = colorScheme) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = modifier.width(120.dp).clickable { onClick() },
        ) {
            Surface(
                modifier =
                    Modifier.fillMaxWidth()
                        .height(180.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .border(
                            width = if (isSelected) 3.dp else 1.dp,
                            color =
                                if (isSelected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant,
                            shape = RoundedCornerShape(12.dp),
                        ),
                color = MaterialTheme.colorScheme.background,
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Top Bar
                    Box(
                        modifier =
                            Modifier.fillMaxWidth()
                                .height(32.dp)
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier =
                                    Modifier.size(12.dp).background(MaterialTheme.colorScheme.primary, CircleShape)
                            )
                            Spacer(Modifier.width(4.dp))
                            Box(
                                modifier =
                                    Modifier.width(40.dp)
                                        .height(8.dp)
                                        .background(
                                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                                            RoundedCornerShape(4.dp),
                                        )
                            )
                        }
                    }

                    // Tabs
                    Row(
                        modifier = Modifier.fillMaxWidth().height(24.dp).background(MaterialTheme.colorScheme.surface),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        repeat(4) { i ->
                            Box(
                                modifier =
                                    Modifier.width(16.dp)
                                        .height(4.dp)
                                        .background(
                                            if (i == 1) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f),
                                            RoundedCornerShape(2.dp),
                                        )
                            )
                        }
                    }

                    // Content Area
                    Box(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            // Mock Schedule Cards
                            repeat(3) { i ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth().height(24.dp),
                                    shape = RoundedCornerShape(4.dp),
                                    color =
                                        if (i == 1) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.secondaryContainer,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            modifier =
                                                Modifier.size(8.dp)
                                                    .background(
                                                        MaterialTheme.colorScheme.primary,
                                                        RoundedCornerShape(2.dp),
                                                    )
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Box(
                                            modifier =
                                                Modifier.weight(1f)
                                                    .height(5.dp)
                                                    .background(
                                                        if (i == 1)
                                                            MaterialTheme.colorScheme.onPrimaryContainer.copy(
                                                                alpha = 0.6f
                                                            )
                                                        else
                                                            MaterialTheme.colorScheme.onSecondaryContainer.copy(
                                                                alpha = 0.55f
                                                            ),
                                                        RoundedCornerShape(2.dp),
                                                    )
                                        )
                                    }
                                }
                            }
                        }

                        // FAB
                        Box(
                            modifier =
                                Modifier.align(Alignment.BottomEnd)
                                    .size(24.dp)
                                    .background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier =
                                    Modifier.size(10.dp)
                                        .background(MaterialTheme.colorScheme.onPrimaryContainer, CircleShape)
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = name,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
            )
        }
    }
}
