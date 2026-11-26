package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.components.ArabicFontsCollapsibleGroup
import com.example.ui.components.BackgroundMediaLibraryCollapsibleGroup
import com.example.ui.components.CuratedBackgroundLibraryDialog
import com.example.ui.components.MadinahMushafSettingsCollapsibleGroup
import com.example.ui.components.PersistentLivePreviewPanel
import com.example.ui.components.PersonalSignatureCollapsibleGroup
import com.example.ui.components.QuranFontValidationDialog
import com.example.ui.components.QuranTextStylingCollapsibleGroup
import com.example.ui.components.RecitationInfoHeaderCollapsibleGroup
import com.example.ui.components.ReciterAndRecitationCollapsibleGroup
import com.example.ui.components.SocialMediaIconsCollapsibleGroup
import com.example.ui.components.SurahAndVerseSelectionCollapsibleGroup
import com.example.ui.components.TextAndTashkeelColorsCollapsibleGroup
import com.example.ui.components.VersePositionAndSizeCollapsibleGroup
import com.example.ui.components.VideoQualityAndExportCollapsibleGroup
import com.example.ui.theme.LocalTasneemColors
import com.example.ui.theme.TasneemOrange
import com.example.viewmodel.StudioUiState
import com.example.viewmodel.TasneemScreen
import com.example.viewmodel.TasneemViewModel

/**
 * Tasneem Quranic Video Creation Studio Screen (Requirements 01..14).
 * Enforces a FIXED Persistent Live Preview ("البث الحي") at the top of the screen while
 * all collapsible editing groups scroll smoothly underneath it in a LazyColumn.
 */
@Composable
fun TasneemStudioScreen(
    uiState: StudioUiState,
    viewModel: TasneemViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val colors = LocalTasneemColors.current
    val isFullscreen = uiState.currentScreen == TasneemScreen.FULLSCREEN_PREVIEW

    BackHandler {
        if (isFullscreen) {
            viewModel.closeFullscreenPreview()
        } else {
            viewModel.navigateToHome()
        }
    }

    // Native Android Photo Picker Launchers for Phone Image & Phone Video
    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.onPhoneMediaPicked(uri, isVideo = false)
        }
    }

    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.onPhoneMediaPicked(uri, isVideo = true)
        }
    }

    // Storage Access Framework (ACTION_OPEN_DOCUMENT) launcher for video files from Files/Downloads
    val safVideoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.onPhoneMediaPicked(uri, isVideo = true)
        }
    }

    // Storage Access Framework (ACTION_OPEN_DOCUMENT) launcher for importing .TTF and .OTF fonts (Section 3)
    val fontPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.onCustomFontPickedFromPhone(uri)
        }
    }

    // All 12 Collapsible Studio Groups start collapsed (false) on startup for a clean, focused workspace
    val studioGroupIds = remember { listOf(0, 1, 2, 3, 4, 5, 6, 7, 9, 10, 11, 12) }
    val expandedGroups = remember {
        mutableStateMapOf(
            0 to false,  // إعدادات المصحف
            1 to false,  // القارئ والتلاوة
            2 to false,  // اختيار السورة والآيات
            3 to false,  // إعدادات معلومات التلاوة
            4 to false,  // الخطوط العربية
            5 to false,  // النص القرآني
            6 to false,  // ألوان النص والتشكيل
            7 to false,  // موضع وحجم الآيات
            9 to false,  // الخلفيات والصور والفيديوهات
            10 to false, // التوقيع الشخصي والعلامة المائية
            11 to false, // أيقونات التواصل الاجتماعي
            12 to false  // إعدادات الفيديو والجودة والتصدير
        )
    }

    fun isGroupExpanded(index: Int): Boolean = expandedGroups[index] == true
    fun toggleGroup(index: Int) {
        expandedGroups[index] = !(expandedGroups[index] ?: false)
    }

    Column(
        modifier = modifier.fillMaxSize()
    ) {
        // 1. PERSISTENT LIVE PREVIEW ("البث الحي") - FIXED AT TOP, NEVER SCROLLS OUT OF VIEW
        PersistentLivePreviewPanel(
            surahNameAr = uiState.selectedSurah.nameAr,
            selectedVerses = uiState.selectedVerses,
            reciterNameAr = uiState.selectedReciter.nameAr,
            playbackSyncStateFlow = viewModel.playbackSyncState,
            audioDownloadState = uiState.audioDownloadState,
            phoneMedia = uiState.phoneMedia,
            textStyle = uiState.textStyle,
            recitationHeader = uiState.recitationHeader,
            verseTransition = uiState.verseTransition,
            watermark = uiState.watermark,
            aspectRatio = uiState.aspectRatio,
            isFullscreen = isFullscreen,
            onTogglePlayPause = viewModel::togglePlayPause,
            onSeekToMs = viewModel::seekToOverallPosition,
            onUpdateWatermarkPosition = viewModel::updateWatermarkPosition,
            onUpdateTextPosition = viewModel::updateTextPosition,
            onUpdateSurahHeaderPosition = { x, y ->
                viewModel.updateSurahHeaderElement { it.copy(normalizedX = x, normalizedY = y) }
            },
            onUpdateVerseNumberPosition = { x, y ->
                viewModel.updateVerseNumberHeaderElement { it.copy(normalizedX = x, normalizedY = y) }
            },
            onUpdateReciterHeaderPosition = { x, y ->
                viewModel.updateReciterHeaderElement { it.copy(normalizedX = x, normalizedY = y) }
            },
            onToggleFullscreen = {
                if (isFullscreen) viewModel.closeFullscreenPreview()
                else viewModel.openFullscreenPreview()
            }
        )

        // 2. LAZY SCROLLABLE COLLAPSIBLE STUDIO GROUPS BELOW THE FIXED LIVE PREVIEW
        if (!isFullscreen) {
            val totalSelectedVerses = (uiState.endVerse - uiState.startVerse + 1).coerceAtLeast(1)
            val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .testTag("studio_settings_lazy_column"),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 12.dp,
                    bottom = navBarBottomPadding + 24.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "header_controls_bar") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "أقسام إعدادات الاستوديو والمصحف",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.textSecondary
                        )
                        val allExpanded = studioGroupIds.all { expandedGroups[it] == true }
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = colors.elevatedSurface,
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable {
                                    val target = !allExpanded
                                    for (i in studioGroupIds) expandedGroups[i] = target
                                }
                                .testTag("toggle_all_collapsible_groups_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (allExpanded) Icons.Default.UnfoldLess else Icons.Default.UnfoldMore,
                                    contentDescription = null,
                                    tint = TasneemOrange,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = if (allExpanded) "طي جميع الأقسام" else "فتح جميع الأقسام",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TasneemOrange
                                )
                            }
                        }
                    }
                }

                // Group 1: القارئ والتلاوة
                item(key = "group_1_reciter") {
                    ReciterAndRecitationCollapsibleGroup(
                        expanded = isGroupExpanded(1),
                        onToggleExpanded = { toggleGroup(1) },
                        selectedReciter = uiState.selectedReciter,
                        totalSelectedVerses = totalSelectedVerses,
                        audioDownloadState = uiState.audioDownloadState,
                        onOpenReciterModal = { viewModel.setReciterSelectorVisible(true) },
                        onDownloadAudio = viewModel::downloadSelectedVersesAudio,
                        onResetReciter = viewModel::resetReciterToDefault
                    )
                }

                // Group 2: اختيار السورة والآيات
                item(key = "group_2_surah_verses") {
                    SurahAndVerseSelectionCollapsibleGroup(
                        expanded = isGroupExpanded(2),
                        onToggleExpanded = { toggleGroup(2) },
                        selectedSurah = uiState.selectedSurah,
                        startVerse = uiState.startVerse,
                        endVerse = uiState.endVerse,
                        onOpenSurahModal = { viewModel.setSurahSelectorVisible(true) },
                        onUpdateVerseRange = viewModel::updateVerseRange,
                        onResetVerseRange = viewModel::resetVerseRange
                    )
                }

                // Dedicated Madinah Mushaf Section ("إعدادات المصحف")
                item(key = "group_0_mushaf") {
                    MadinahMushafSettingsCollapsibleGroup(
                        expanded = isGroupExpanded(0),
                        onToggleExpanded = { toggleGroup(0) },
                        mushafConfig = uiState.mushafConfig,
                        onSelectBasmalaRuleMode = viewModel::updateMushafBasmalaRuleMode,
                        onToggleWaqfSymbols = viewModel::toggleMushafWaqfSymbols,
                        onResetMushafConfig = viewModel::resetMushafConfig
                    )
                }

                // Group 3: إعدادات معلومات التلاوة
                item(key = "group_3_recitation_info") {
                    RecitationInfoHeaderCollapsibleGroup(
                        expanded = isGroupExpanded(3),
                        onToggleExpanded = { toggleGroup(3) },
                        headerConfig = uiState.recitationHeader,
                        onUpdateSurahHeader = viewModel::updateSurahHeaderElement,
                        onResetSurahHeader = viewModel::resetSurahHeaderElement,
                        onUpdateVerseNumberHeader = viewModel::updateVerseNumberHeaderElement,
                        onResetVerseNumberHeader = viewModel::resetVerseNumberHeaderElement,
                        onUpdateReciterHeader = viewModel::updateReciterHeaderElement,
                        onResetReciterHeader = viewModel::resetReciterHeaderElement
                    )
                }

                // Group 4: الخطوط العربية
                item(key = "group_4_arabic_fonts") {
                    ArabicFontsCollapsibleGroup(
                        expanded = isGroupExpanded(4),
                        onToggleExpanded = { toggleGroup(4) },
                        textStyle = uiState.textStyle,
                        importedFonts = uiState.importedFonts,
                        fontImportMessageAr = uiState.fontImportMessageAr,
                        fontImportWarningAr = uiState.fontImportWarningAr,
                        onSelectFont = viewModel::updateArabicFont,
                        onSelectImportedFont = viewModel::selectImportedFont,
                        onDeleteImportedFont = viewModel::removeImportedFont,
                        onImportFontFromPhone = {
                            fontPickerLauncher.launch(
                                arrayOf(
                                    "font/ttf",
                                    "font/otf",
                                    "application/x-font-ttf",
                                    "application/x-font-opentype",
                                    "application/font-sfnt",
                                    "application/octet-stream",
                                    "*/*"
                                )
                            )
                        },
                        onToggleQuranicFallback = viewModel::toggleQuranicFontFallback,
                        onOpenValidationLab = { viewModel.setFontValidationModalVisible(true) },
                        onResetFont = viewModel::resetArabicFont
                    )
                }

                // Group 5: النص القرآني
                item(key = "group_5_quran_text") {
                    QuranTextStylingCollapsibleGroup(
                        expanded = isGroupExpanded(5),
                        onToggleExpanded = { toggleGroup(5) },
                        textStyle = uiState.textStyle,
                        onToggleSingleLineDisplay = viewModel::toggleSingleLineDisplay,
                        onUpdateFontSize = viewModel::updateFontSizeSp,
                        onResetFontSize = viewModel::resetFontSizeSp,
                        onUpdateLineSpacing = viewModel::updateLineSpacing,
                        onResetLineSpacing = viewModel::resetLineSpacing,
                        onSelectAlignment = viewModel::updateTextAlignment,
                        onResetAlignment = viewModel::resetTextAlignment,
                        onToggleBold = viewModel::updateTextBold,
                        onToggleTafsir = viewModel::toggleShowTafsir,
                        onToggleTranslation = viewModel::toggleShowTranslation
                    )
                }

                // Group 6: ألوان النص والتشكيل
                item(key = "group_6_colors_tashkeel") {
                    TextAndTashkeelColorsCollapsibleGroup(
                        expanded = isGroupExpanded(6),
                        onToggleExpanded = { toggleGroup(6) },
                        textStyle = uiState.textStyle,
                        onUpdateMainTextColorHex = viewModel::updateMainTextColorHex,
                        onResetMainTextColor = viewModel::resetMainTextColor,
                        onToggleIndependentTashkeel = viewModel::toggleIndependentTashkeelColor,
                        onUpdateTashkeelColorHex = viewModel::updateTashkeelColorHex,
                        onResetTashkeelColor = viewModel::resetTashkeelColor
                    )
                }

                // Group 7: موضع وحجم الآيات
                item(key = "group_7_position_size") {
                    VersePositionAndSizeCollapsibleGroup(
                        expanded = isGroupExpanded(7),
                        onToggleExpanded = { toggleGroup(7) },
                        aspectRatio = uiState.aspectRatio,
                        textStyle = uiState.textStyle,
                        onUpdateTextPosition = viewModel::updateTextPosition,
                        onRestoreAutoPositioning = viewModel::restoreAutomaticPositioning
                    )
                }

                // Group 9: الخلفيات والصور والفيديوهات
                item(key = "group_9_backgrounds") {
                    BackgroundMediaLibraryCollapsibleGroup(
                        expanded = isGroupExpanded(9),
                        onToggleExpanded = { toggleGroup(9) },
                        phoneMedia = uiState.phoneMedia,
                        isImportingMedia = uiState.isImportingMedia,
                        mediaImportMessageAr = uiState.mediaImportMessageAr,
                        onOpenCuratedLibrary = { viewModel.setCuratedLibraryModalVisible(true) },
                        onChooseImageFromPhone = {
                            imagePickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        onChooseVideoFromPhone = {
                            videoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                            )
                        },
                        onChooseVideoFromSaf = {
                            safVideoPickerLauncher.launch(
                                arrayOf(
                                    "video/*",
                                    "video/mp4",
                                    "video/webm",
                                    "video/x-matroska",
                                    "video/quicktime"
                                )
                            )
                        },
                        onUpdateCropMode = viewModel::updateMediaCropMode,
                        onUpdateScale = viewModel::updateMediaScale,
                        onResetScale = viewModel::resetMediaScale,
                        onUpdateOffset = viewModel::updateMediaOffset,
                        onResetOffset = viewModel::resetMediaOffset,
                        onUpdateBrightness = viewModel::updateMediaBrightness,
                        onResetBrightness = viewModel::resetMediaBrightness,
                        onUpdateDimLevel = viewModel::updateMediaDimLevel,
                        onResetDimLevel = viewModel::resetMediaDimLevel,
                        onUpdateLoopVideo = viewModel::updateVideoLoopInExport
                    )
                }

                // Group 10: التوقيع الشخصي والعلامة المائية
                item(key = "group_10_signature") {
                    PersonalSignatureCollapsibleGroup(
                        expanded = isGroupExpanded(10),
                        onToggleExpanded = { toggleGroup(10) },
                        watermark = uiState.watermark,
                        onToggleEnabled = viewModel::toggleWatermarkEnabled,
                        onUpdateSignatureText = viewModel::updateSignatureText,
                        onResetSignatureText = viewModel::resetSignatureText,
                        onSelectSignatureFont = viewModel::updateSignatureFont,
                        onResetSignatureFont = viewModel::resetSignatureFont,
                        onSelectSignatureColorHex = viewModel::updateSignatureColorHex,
                        onResetSignatureColor = viewModel::resetSignatureColor,
                        onApplyPreset = viewModel::applyWatermarkPreset,
                        onResetPosition = viewModel::resetWatermarkPosition,
                        onUpdateFontSize = viewModel::updateWatermarkFontSize,
                        onResetFontSize = viewModel::resetWatermarkFontSize,
                        onUpdateScale = viewModel::updateWatermarkScale,
                        onResetScale = viewModel::resetWatermarkScale,
                        onUpdateOpacity = viewModel::updateWatermarkOpacity,
                        onResetOpacity = viewModel::resetWatermarkOpacity,
                        onUpdateMargin = viewModel::updateWatermarkMargin,
                        onResetMargin = viewModel::resetWatermarkMargin,
                        onToggleShadow = viewModel::toggleWatermarkShadow,
                        onToggleGlow = viewModel::toggleWatermarkGlow
                    )
                }

                // Group 11: أيقونات التواصل الاجتماعي
                item(key = "group_11_social_icons") {
                    SocialMediaIconsCollapsibleGroup(
                        expanded = isGroupExpanded(11),
                        onToggleExpanded = { toggleGroup(11) },
                        watermark = uiState.watermark,
                        onTogglePlatform = viewModel::toggleSocialPlatform,
                        onSelectSocialIconStyle = viewModel::updateSocialIconStyle,
                        onResetSocialIconStyle = viewModel::resetSocialIconStyle,
                        onUpdateIconsSizeDp = viewModel::updateSocialIconsSizeDp,
                        onResetIconsSizeDp = viewModel::resetSocialIconsSizeDp,
                        onUpdateIconsOffsetY = viewModel::updateSocialIconsOffsetY,
                        onResetSocialIcons = viewModel::resetSocialIconsSettings
                    )
                }

                // Group 12: إعدادات الفيديو والجودة والتصدير
                item(key = "group_12_export") {
                    VideoQualityAndExportCollapsibleGroup(
                        expanded = isGroupExpanded(12),
                        onToggleExpanded = { toggleGroup(12) },
                        selectedSurah = uiState.selectedSurah,
                        startVerse = uiState.startVerse,
                        endVerse = uiState.endVerse,
                        reciterNameAr = uiState.selectedReciter.nameAr,
                        hasPhoneMedia = !uiState.phoneMedia.uriString.isNullOrBlank(),
                        audioDownloadState = uiState.audioDownloadState,
                        resolution = uiState.resolution,
                        aspectRatio = uiState.aspectRatio,
                        exportState = uiState.exportState,
                        onSelectAspectRatio = viewModel::updateAspectRatio,
                        onResetAspectRatio = viewModel::resetAspectRatio,
                        onSelectResolution = viewModel::updateVideoResolution,
                        onResetResolution = viewModel::resetVideoResolution,
                        onStartMp4Export = viewModel::startMp4VideoExport,
                        onCancelExport = viewModel::cancelMp4Export,
                        onSaveVideoToGallery = { viewModel.saveVideoToPhoneGallery(context) },
                        onOpenVideo = { viewModel.openExportedVideo(context) },
                        onShareVideo = { viewModel.shareExportedVideo(context) }
                    )
                }

                item(key = "bottom_spacer") {
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }

    // Curated Nature & Islamic Background Media Library Dialog (Requirement 14)
    if (uiState.showCuratedLibraryModal) {
        CuratedBackgroundLibraryDialog(
            repository = viewModel.curatedMediaRepository,
            selectedItemId = uiState.phoneMedia.curatedItemId,
            isDownloading = uiState.isDownloadingCuratedMedia,
            onSelectItem = viewModel::selectCuratedBackgroundItem,
            onDismiss = { viewModel.setCuratedLibraryModalVisible(false) }
        )
    }

    // Intelligent Quranic Font Validation Dialog (Sections 4, 5, 6)
    val validationReport = uiState.activeFontValidationReport
    if (uiState.showFontValidationModal && validationReport != null) {
        QuranFontValidationDialog(
            report = validationReport,
            textStyle = uiState.textStyle,
            onToggleFallback = viewModel::toggleQuranicFontFallback,
            onDismiss = { viewModel.setFontValidationModalVisible(false) }
        )
    }
}
