package com.marcoslorcar.clementime.screenshots

import android.content.res.Configuration
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.outlined.School
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.marcoslorcar.clementime.R
import com.marcoslorcar.clementime.ui.components.ClemenTimeTopBar
import com.marcoslorcar.clementime.ui.components.PageInfoFilled
import com.marcoslorcar.clementime.ui.components.PageInfoOutlined
import com.marcoslorcar.clementime.ui.components.ViewWeekFilled
import com.marcoslorcar.clementime.ui.components.ViewWeekOutlined
import com.marcoslorcar.clementime.ui.screens.conflictresolver.SolutionsSheetContent
import com.marcoslorcar.clementime.ui.screens.schedule.ScheduleContent
import com.marcoslorcar.clementime.ui.screens.scheduleimport.ImportLibraryContent
import com.marcoslorcar.clementime.ui.screens.scheduleimport.ScheduleDiffSheetContent
import com.marcoslorcar.clementime.ui.screens.settings.MoreActions
import com.marcoslorcar.clementime.ui.screens.settings.MoreContent
import com.marcoslorcar.clementime.ui.screens.subject.AddEditSubjectContent
import com.marcoslorcar.clementime.ui.screens.subject.ExamViewMode
import com.marcoslorcar.clementime.ui.screens.subject.SubjectsContent
import com.marcoslorcar.clementime.ui.theme.ClemenTimeTheme

private const val PHONE_SPEC = "spec:width=1080px,height=2340px,dpi=420"
private const val TABLET_SPEC = "spec:width=1920px,height=1200px,dpi=240"

@Composable
private fun StoreScreenShell(
    selectedTabIndex: Int,
    darkTheme: Boolean,
    isTablet: Boolean = false,
    selectedTheme: String = "clementine",
    content: @Composable () -> Unit,
) {
    ClemenTimeTheme(
        darkTheme = darkTheme,
        dynamicColor = false,
        selectedTheme = selectedTheme,
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            NavigationSuiteScaffold(
                layoutType =
                    if (isTablet) {
                        NavigationSuiteType.WideNavigationRailCollapsed
                    } else {
                        NavigationSuiteType.ShortNavigationBarCompact
                    },
                navigationSuiteItems = {
                    item(
                        selected = selectedTabIndex == 0,
                        onClick = {},
                        icon = {
                            Icon(
                                imageVector = if (selectedTabIndex == 0) ViewWeekFilled else ViewWeekOutlined,
                                contentDescription = stringResource(R.string.schedule_screen_title),
                            )
                        },
                        label = { Text(stringResource(R.string.schedule_screen_title)) },
                    )
                    item(
                        selected = selectedTabIndex == 1,
                        onClick = {},
                        icon = {
                            Icon(
                                imageVector = if (selectedTabIndex == 1) Icons.Filled.School else Icons.Outlined.School,
                                contentDescription = stringResource(R.string.subjects_screen_title),
                            )
                        },
                        label = { Text(stringResource(R.string.subjects_screen_title)) },
                    )
                    item(
                        selected = selectedTabIndex == 2,
                        onClick = {},
                        icon = {
                            Icon(
                                imageVector = if (selectedTabIndex == 2) PageInfoFilled else PageInfoOutlined,
                                contentDescription = stringResource(R.string.more_screen_title),
                            )
                        },
                        label = { Text(stringResource(R.string.more_screen_title)) },
                    )
                },
            ) {
                content()
            }
        }
    }
}

@Composable
private fun ScheduleShot(
    isSpanish: Boolean,
    darkTheme: Boolean,
    highContrast: Boolean = false,
    selectedTheme: String = "clementine",
    isTablet: Boolean = false,
) {
    val fixtures = remember(isSpanish) { StoreScreenshotFixtures.build(isSpanish) }
    val state =
        remember(fixtures, highContrast) {
            StoreScreenshotFixtures.scheduleState(fixtures, highContrast = highContrast)
        }
    StoreScreenShell(
        selectedTabIndex = 0,
        darkTheme = darkTheme,
        isTablet = isTablet,
        selectedTheme = selectedTheme,
    ) {
        ScheduleContent(
            uiState = state,
            onChangeTab = {},
            onNavigateToImport = {},
            onNavigateToConflictResolver = {},
        )
    }
}

@Composable
private fun ExamsShot(
    isSpanish: Boolean,
    darkTheme: Boolean,
    viewMode: ExamViewMode,
    selectedTheme: String = "clementine",
    isTablet: Boolean = false,
) {
    val fixtures = remember(isSpanish) { StoreScreenshotFixtures.build(isSpanish) }
    val state =
        remember(fixtures, viewMode) {
            StoreScreenshotFixtures.examsState(fixtures, viewMode = viewMode, highContrast = true)
        }
    StoreScreenShell(
        selectedTabIndex = 1,
        darkTheme = darkTheme,
        isTablet = isTablet,
        selectedTheme = selectedTheme,
    ) {
        SubjectsContent(
            uiState = state,
            onEvent = {},
            onNavigateToAddEditSubject = {},
            onNavigateToSchedule = { _, _ -> },
            onNavigateToImport = {},
        )
    }
}

@Composable
private fun LabOptimizerShot(
    isSpanish: Boolean,
    darkTheme: Boolean,
    selectedTheme: String = "clementine",
) {
    val fixtures = remember(isSpanish) { StoreScreenshotFixtures.build(isSpanish) }
    ClemenTimeTheme(
        darkTheme = darkTheme,
        dynamicColor = false,
        selectedTheme = selectedTheme,
    ) {
        Scaffold(
            topBar = {
                ClemenTimeTopBar(
                    title = stringResource(R.string.conflict_resolver_title),
                    onNavigateBack = {},
                )
            }
        ) { innerPadding ->
            Surface(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                SolutionsSheetContent(
                    solutions = fixtures.optimizerSolutions,
                    subjects = fixtures.optimizerSubjects,
                    onSelectSolution = {},
                    onboardingTooltipsEnabled = false,
                    hasSeenApplyTooltip = true,
                )
            }
        }
    }
}

@Composable
private fun FacultyCatalogShot(
    isSpanish: Boolean,
    darkTheme: Boolean,
    selectedTheme: String = "espresso",
) {
    val fixtures = remember(isSpanish) { StoreScreenshotFixtures.build(isSpanish) }
    ClemenTimeTheme(
        darkTheme = darkTheme,
        dynamicColor = false,
        selectedTheme = selectedTheme,
    ) {
        Surface(modifier = Modifier.fillMaxSize()) {
            ImportLibraryContent(
                files = fixtures.catalogFiles,
                searchQuery = "",
                onNavigateBack = {},
                onFileClick = {},
                onDeleteFileClick = {},
                onSelectNewFileClick = {},
                onUpdateSearchQuery = {},
                onCreateSubjectClick = {},
            )
        }
    }
}

@Composable
private fun ScheduleDiffShot(
    isSpanish: Boolean,
    darkTheme: Boolean,
    selectedTheme: String = "grape",
) {
    val fixtures = remember(isSpanish) { StoreScreenshotFixtures.build(isSpanish) }
    ClemenTimeTheme(
        darkTheme = darkTheme,
        dynamicColor = false,
        selectedTheme = selectedTheme,
    ) {
        Surface(modifier = Modifier.fillMaxSize()) {
            ScheduleDiffSheetContent(
                diffs = fixtures.slotDiffs,
                onApply = {},
                onIgnore = {},
            )
        }
    }
}

@Composable
private fun SubjectDetailsShot(
    isSpanish: Boolean,
    darkTheme: Boolean,
    selectedTheme: String = "matcha",
) {
    val fixtures = remember(isSpanish) { StoreScreenshotFixtures.build(isSpanish) }
    ClemenTimeTheme(
        darkTheme = darkTheme,
        dynamicColor = false,
        selectedTheme = selectedTheme,
    ) {
        Surface(modifier = Modifier.fillMaxSize()) {
            AddEditSubjectContent(
                uiState = fixtures.featuredSubjectState,
                onBack = {},
                onNavigateToSchedule = { _, _ -> },
                onUpdateCode = {},
                onUpdateName = {},
                onUpdateColor = {},
                onUpdateSemester = {},
                onUpdateNotesText = {},
                onUpdateActive = {},
                onRemoveAttachedFile = {},
                onDeleteSlot = {},
                onAddSlot = {},
                onDuplicateSlot = {},
                onSaveSubject = {},
                onToggleEditMode = {},
                onOpenSlotEditor = {},
                onCloseSlotEditor = {},
                onSaveSlotFromEditor = {},
            )
        }
    }
}

@Composable
private fun ThemesMoreShot(isSpanish: Boolean, darkTheme: Boolean) {
    val fixtures = remember(isSpanish) { StoreScreenshotFixtures.build(isSpanish) }
    StoreScreenShell(selectedTabIndex = 2, darkTheme = darkTheme, selectedTheme = "clementine") {
        MoreContent(
            uiState = fixtures.moreState,
            actions =
                MoreActions(
                    onThemeChanged = {},
                    onLanguageChanged = {},
                    onToggleScrollableTabs = {},
                    onToggleShowNowLine = {},
                    onNowLineStyleChanged = {},
                    onToggleHighContrast = {},
                    onThemeSelected = {},
                    onDayStartTimeChanged = {},
                    onDayEndTimeChanged = {},
                    onGithubRepoUrlChanged = {},
                    onToggleOnboardingTooltips = {},
                    onExportData = { _, _, _ -> },
                    onPeriodConfigChanged = {},
                    onExportIcsBoundaries = { _, _, _, _ -> },
                    onSyncModeChanged = {},
                    onCheckUpdatesNow = {},
                    onDebugShowFcmStatus = {},
                    onDebugResetHashes = {},
                    onDebugSimulateDiff = {},
                    onDebugResetOnboarding = {},
                    onShowWhatsNew = {},
                    onDebugSimulateUpdate = {},
                    onImportClick = {},
                ),
        )
    }
}

// -----------------------------------------------------------------------------
// Phone Screenshots — English (en-US)
// Covers all 5 themes (Clementine, Matcha, Blueberry, Espresso, Grape),
// High Contrast cards, and the Home Screen Timeline Widget.
// -----------------------------------------------------------------------------

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun PhoneEn01ScheduleDark() = ScheduleShot(isSpanish = false, darkTheme = true, selectedTheme = "clementine")

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "en", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true)
@Composable
fun PhoneEn02ScheduleHighContrast() =
    ScheduleShot(
        isSpanish = false,
        darkTheme = false,
        highContrast = true,
        selectedTheme = "matcha",
    )

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun PhoneEn03ExamsCalendar() =
    ExamsShot(
        isSpanish = false,
        darkTheme = true,
        viewMode = ExamViewMode.CALENDAR,
        selectedTheme = "clementine",
    )

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "en", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true)
@Composable
fun PhoneEn04ExamsListLight() =
    ExamsShot(
        isSpanish = false,
        darkTheme = false,
        viewMode = ExamViewMode.LIST,
        selectedTheme = "blueberry",
    )

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun PhoneEn05LabOptimizer() = LabOptimizerShot(isSpanish = false, darkTheme = true, selectedTheme = "clementine")

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun PhoneEn06WidgetHomeScreen() = WidgetHomeScreenShot(isSpanish = false, highContrast = true, isDarkWidget = true)

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "en", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true)
@Composable
fun PhoneEn07FacultyCatalog() = FacultyCatalogShot(isSpanish = false, darkTheme = false, selectedTheme = "espresso")

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun PhoneEn08ScheduleDiff() = ScheduleDiffShot(isSpanish = false, darkTheme = true, selectedTheme = "grape")

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "en", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true)
@Composable
fun PhoneEn09SubjectDetails() = SubjectDetailsShot(isSpanish = false, darkTheme = false, selectedTheme = "matcha")

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun PhoneEn10ThemesAndSync() = ThemesMoreShot(isSpanish = false, darkTheme = true)

// -----------------------------------------------------------------------------
// Phone Screenshots — Spanish (es-ES)
// -----------------------------------------------------------------------------

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "es", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun PhoneEs01ScheduleDark() = ScheduleShot(isSpanish = true, darkTheme = true, selectedTheme = "clementine")

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "es", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true)
@Composable
fun PhoneEs02ScheduleHighContrast() =
    ScheduleShot(
        isSpanish = true,
        darkTheme = false,
        highContrast = true,
        selectedTheme = "matcha",
    )

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "es", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun PhoneEs03ExamsCalendar() =
    ExamsShot(
        isSpanish = true,
        darkTheme = true,
        viewMode = ExamViewMode.CALENDAR,
        selectedTheme = "clementine",
    )

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "es", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true)
@Composable
fun PhoneEs04ExamsListLight() =
    ExamsShot(
        isSpanish = true,
        darkTheme = false,
        viewMode = ExamViewMode.LIST,
        selectedTheme = "blueberry",
    )

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "es", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun PhoneEs05LabOptimizer() = LabOptimizerShot(isSpanish = true, darkTheme = true, selectedTheme = "clementine")

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "es", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun PhoneEs06WidgetHomeScreen() = WidgetHomeScreenShot(isSpanish = true, highContrast = true, isDarkWidget = true)

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "es", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true)
@Composable
fun PhoneEs07FacultyCatalog() = FacultyCatalogShot(isSpanish = true, darkTheme = false, selectedTheme = "espresso")

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "es", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun PhoneEs08ScheduleDiff() = ScheduleDiffShot(isSpanish = true, darkTheme = true, selectedTheme = "grape")

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "es", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true)
@Composable
fun PhoneEs09SubjectDetails() = SubjectDetailsShot(isSpanish = true, darkTheme = false, selectedTheme = "matcha")

@PreviewTest
@Preview(device = PHONE_SPEC, locale = "es", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun PhoneEs10ThemesAndSync() = ThemesMoreShot(isSpanish = true, darkTheme = true)

// -----------------------------------------------------------------------------
// Tablet 10" Screenshots — English & Spanish
// -----------------------------------------------------------------------------

@PreviewTest
@Preview(device = TABLET_SPEC, locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun TabletEn01Schedule() =
    ScheduleShot(
        isSpanish = false,
        darkTheme = true,
        highContrast = true,
        selectedTheme = "clementine",
        isTablet = true,
    )

@PreviewTest
@Preview(device = TABLET_SPEC, locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun TabletEn02ExamsCalendar() =
    ExamsShot(
        isSpanish = false,
        darkTheme = true,
        viewMode = ExamViewMode.CALENDAR,
        selectedTheme = "clementine",
        isTablet = true,
    )

@PreviewTest
@Preview(device = TABLET_SPEC, locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun TabletEn03LabOptimizer() =
    LabOptimizerShot(
        isSpanish = false,
        darkTheme = true,
        selectedTheme = "blueberry",
    )

@PreviewTest
@Preview(device = TABLET_SPEC, locale = "es", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun TabletEs01Schedule() =
    ScheduleShot(
        isSpanish = true,
        darkTheme = true,
        highContrast = true,
        selectedTheme = "clementine",
        isTablet = true,
    )

@PreviewTest
@Preview(device = TABLET_SPEC, locale = "es", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun TabletEs02ExamsCalendar() =
    ExamsShot(
        isSpanish = true,
        darkTheme = true,
        viewMode = ExamViewMode.CALENDAR,
        selectedTheme = "clementine",
        isTablet = true,
    )

@PreviewTest
@Preview(device = TABLET_SPEC, locale = "es", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun TabletEs03LabOptimizer() =
    LabOptimizerShot(
        isSpanish = true,
        darkTheme = true,
        selectedTheme = "blueberry",
    )
