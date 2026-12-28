package com.mandrecode.tempo.features.routines.presentation.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.TextFieldValue
import com.mandrecode.tempo.core.domain.model.DayOfWeek
import com.mandrecode.tempo.core.domain.model.VacationPeriod
import com.mandrecode.tempo.core.ui.adaptive.SheetPlacement
import com.mandrecode.tempo.core.ui.adaptive.rememberSheetPlacement
import com.mandrecode.tempo.core.ui.components.HandleReminderPermissions
import com.mandrecode.tempo.core.ui.components.TempoModalBottomSheet
import com.mandrecode.tempo.core.ui.components.TempoTimePickerDialog
import com.mandrecode.tempo.core.ui.editor.EDITOR_AUTO_SAVE_DEBOUNCE_MS
import com.mandrecode.tempo.core.ui.editor.EditorBackHandler
import com.mandrecode.tempo.core.ui.editor.EditorFocusState
import com.mandrecode.tempo.core.ui.editor.EditorSheetLayout
import com.mandrecode.tempo.core.ui.editor.EditorSlideContainer
import com.mandrecode.tempo.core.ui.editor.canAutosaveEditorTitle
import com.mandrecode.tempo.core.ui.editor.editorSaveableKey
import com.mandrecode.tempo.core.ui.editor.rememberEditorAutosaveController
import com.mandrecode.tempo.core.ui.editor.resolveEditorTitleEdit
import com.mandrecode.tempo.core.ui.theme.LocalIsDarkTheme
import com.mandrecode.tempo.core.ui.theme.TempoIcon
import com.mandrecode.tempo.core.ui.theme.getMaterialYouColors
import com.mandrecode.tempo.core.ui.theme.getMonochromeColor
import com.mandrecode.tempo.core.ui.theme.getPastelColors
import com.mandrecode.tempo.core.ui.theme.resolveColor
import com.mandrecode.tempo.core.ui.theme.resolveColorToKey
import com.mandrecode.tempo.core.ui.util.DebouncedSnapshotEffect
import com.mandrecode.tempo.core.ui.util.DescriptionEditorState
import com.mandrecode.tempo.core.ui.util.rememberFrozenWhileHidden
import com.mandrecode.tempo.core.ui.util.selectRandomColor
import com.mandrecode.tempo.features.routines.domain.model.Habit
import com.mandrecode.tempo.features.routines.domain.model.HabitChain
import com.mandrecode.tempo.features.routines.domain.model.HabitType
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.ChainMemberRef
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.HabitSheetTab
import com.mandrecode.tempo.infrastructure.permissions.hasNotificationPermissions
import com.mandrecode.tempo.util.findChainForHabit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format.FormatStringsInDatetimeFormats
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

@OptIn(
    ExperimentalMaterial3Api::class,
    FormatStringsInDatetimeFormats::class,
)
@Composable
internal fun HabitBottomSheetContent(
    formState: RoutinesContract.HabitFormState,
    selectedDate: kotlinx.datetime.LocalDate,
    habits: List<Habit>,
    habitChains: List<HabitChain>,
    onSelectTab: (HabitSheetTab) -> Unit,
    onSetHabitType: (HabitType) -> Unit,
    onSetReminder: (Int, Int, Int, Int, Int) -> Unit,
    onClearReminder: () -> Unit,
    onSetColorKey: (String) -> Unit,
    onClearColor: () -> Unit,
    onSetIcon: (String) -> Unit,
    onClearIcon: () -> Unit,
    onDismiss: () -> Unit,
    onClearErrors: () -> Unit,
    onConfirmHabit: (title: String, description: String) -> Unit,
    onConfirmHabitChain: (title: String, description: String, habitIds: List<Long>) -> Unit,
    modifier: Modifier = Modifier,
    vacationPeriods: List<VacationPeriod> = emptyList(),
    isVacationModeActive: Boolean = false,
    onAutoSaveHabit: ((title: String, description: String) -> Unit)? = null,
    onAutoSaveHabitChain: ((title: String, description: String, habitIds: List<Long>) -> Unit)? = null,
    onDeleteHabit: (() -> Unit)? = null,
    onDeleteHabitChain: (() -> Unit)? = null,
    onSetRepeatDays: ((Set<DayOfWeek>?) -> Unit)? = null,
    onToggleHabitCompletion: ((habitId: Long, isCompleted: Boolean) -> Unit)? = null,
    placement: SheetPlacement? = null,
    dismissRequestKey: Int = 0,
    chainHostActions: HabitChainHostActions? = null,
) {
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val editingTargetId =
        when (formState.selectedTab) {
            HabitSheetTab.HABIT -> formState.editingHabit?.id
            HabitSheetTab.HABIT_CHAIN -> formState.editingHabitChain?.id
        }
    val editorKey =
        remember(formState.editorSessionId, formState.selectedTab, editingTargetId) {
            editorSaveableKey(formState.editorSessionId, formState.selectedTab, editingTargetId)
        }

    var title by rememberSaveable(editorKey) {
        mutableStateOf(
            when (formState.selectedTab) {
                HabitSheetTab.HABIT -> formState.editingHabit?.title.orEmpty()
                HabitSheetTab.HABIT_CHAIN -> formState.editingHabitChain?.title ?: formState.draftChainTitle
            },
        )
    }
    val initialDescription =
        remember(editorKey) {
            when (formState.selectedTab) {
                HabitSheetTab.HABIT -> formState.editingHabit?.description.orEmpty()
                HabitSheetTab.HABIT_CHAIN -> formState.editingHabitChain?.description ?: formState.draftChainDescription
            }
        }
    var savedDescription by
        rememberSaveable(editorKey, stateSaver = TextFieldValue.Saver) {
            mutableStateOf(TextFieldValue(initialDescription))
        }
    val descriptionState = remember(editorKey) { DescriptionEditorState(savedDescription) }
    val updateDescription: (TextFieldValue) -> Unit = { value ->
        savedDescription = value
        descriptionState.update(value)
    }
    var isDescriptionDirty by rememberSaveable(editorKey) { mutableStateOf(false) }

    var selectedHabitIds by rememberSaveable(
        editorKey,
        stateSaver = listSaver(save = { it }, restore = { it }),
    ) {
        mutableStateOf(formState.editingHabitChain?.habitIds ?: emptyList())
    }

    val effectiveChainMembers: List<ChainMemberRef> =
        if (chainHostActions != null) {
            formState.chainMembers
        } else {
            selectedHabitIds.map(ChainMemberRef::Existing)
        }
    val effectiveExistingIds: List<Long> =
        effectiveChainMembers.mapNotNull { (it as? ChainMemberRef.Existing)?.habitId }

    // Nested chain slide state (picker or chained habit; frozen while sliding back so exit never blanks).
    val chainHabitEditor = formState.chainHabitEditor
    var isAddHabitPickerVisible by remember(editorKey) { mutableStateOf(false) }
    var pickerCandidateIds by remember(editorKey) { mutableStateOf<List<Long>>(emptyList()) }
    SideEffect {
        if (chainHabitEditor != null && isAddHabitPickerVisible) {
            isAddHabitPickerVisible = false
        }
    }
    val activeDetailPane =
        when {
            chainHabitEditor != null -> ChainDetailPane.HABIT_EDITOR
            isAddHabitPickerVisible -> ChainDetailPane.PICKER
            else -> null
        }
    val displayDetailPane =
        key(editorKey) {
            rememberFrozenWhileHidden(current = activeDetailPane, isLive = activeDetailPane != null)
        }
    val displayChainHabitEditor =
        key(editorKey) {
            rememberFrozenWhileHidden(current = chainHabitEditor, isLive = chainHabitEditor != null)
        }
    val childKey =
        remember(
            displayChainHabitEditor?.editorSessionId,
            displayChainHabitEditor?.editingHabit?.id,
            displayChainHabitEditor?.editingDraftTempId,
        ) {
            displayChainHabitEditor?.let {
                "chainHabit:${it.editorSessionId}:${it.editingHabit?.id ?: it.editingDraftTempId ?: "new"}"
            } ?: "none"
        }
    var childTitle by rememberSaveable(childKey) { mutableStateOf(displayChainHabitEditor?.title.orEmpty()) }
    val initialChildDescription = remember(childKey) { displayChainHabitEditor?.description.orEmpty() }
    var savedChildDescription by
        rememberSaveable(childKey, stateSaver = TextFieldValue.Saver) {
            mutableStateOf(TextFieldValue(initialChildDescription))
        }
    val childDescriptionState = remember(childKey) { DescriptionEditorState(savedChildDescription) }
    val updateChildDescription: (TextFieldValue) -> Unit = { value ->
        savedChildDescription = value
        childDescriptionState.update(value)
    }
    var isChildDescriptionDirty by rememberSaveable(childKey) { mutableStateOf(false) }
    var isChildTitleError by remember(childKey) { mutableStateOf(false) }

    var isTitleError by remember(editorKey) { mutableStateOf(false) }
    var showPermissionCheck by remember { mutableStateOf(false) }
    var autoSelectedColor by remember {
        mutableStateOf(
            if (formState.editingHabit == null && formState.editingHabitChain == null) {
                formState.selectedColorKey
            } else {
                null
            },
        )
    }
    var autoSelectedIcon by remember {
        mutableStateOf(
            if (formState.editingHabit == null && formState.editingHabitChain == null) {
                formState.selectedIcon
            } else {
                null
            },
        )
    }

    val titleFocusRequester = remember { FocusRequester() }
    val childFocusRequester = remember { FocusRequester() }
    val parentFocusState = remember { EditorFocusState() }
    val childFocusState = remember { EditorFocusState() }
    val currentOnClearReminder by rememberUpdatedState(onClearReminder)
    val currentOnSetColorKey by rememberUpdatedState(onSetColorKey)
    val currentOnSetIcon by rememberUpdatedState(onSetIcon)

    val habitChain =
        remember(formState.editingHabit, habitChains) {
            formState.editingHabit?.let { habit -> findChainForHabit(habit, habitChains) }
        }
    val isHabitInChain =
        remember(habitChain, formState.targetChainId) {
            habitChain != null || formState.targetChainId != null
        }

    // Chained habits carry no reminder, so formattedReminder always formats the parent chain/habit.
    val formattedReminder = rememberFormattedDateTime(formState.reminderDate)
    var showTimePicker by remember { mutableStateOf(false) }
    val onSetReminderClicked: () -> Unit = { showPermissionCheck = true }
    val now = remember { Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()) }

    if (showTimePicker) {
        TempoTimePickerDialog(
            initialHour = formState.reminderDate?.hour ?: now.hour,
            initialMinute = formState.reminderDate?.minute ?: now.minute,
            onConfirm = { hour, minute ->
                onSetReminder(selectedDate.year, selectedDate.month.number, selectedDate.day, hour, minute)
                showTimePicker = false
            },
            onDismiss = { showTimePicker = false },
        )
    }
    if (showPermissionCheck) {
        HandleReminderPermissions(
            show = true,
            onGrantPermissions = {
                showTimePicker = true
                showPermissionCheck = false
            },
            onDismiss = { showPermissionCheck = false },
        )
    }

    val reminderCheckTracker =
        remember {
            object {
                var key: Pair<Habit?, kotlinx.datetime.LocalDateTime?>? = null
            }
        }
    SideEffect {
        val nextKey = formState.editingHabit to formState.reminderDate
        if (reminderCheckTracker.key != nextKey) {
            reminderCheckTracker.key = nextKey
            if (
                formState.editingHabit != null &&
                formState.reminderDate != null &&
                !context.hasNotificationPermissions()
            ) {
                currentOnClearReminder()
            }
        }
    }

    val isDarkTheme = LocalIsDarkTheme.current
    val colorScheme = MaterialTheme.colorScheme
    val materialYouColors = getMaterialYouColors(colorScheme)
    val pastelColors = getPastelColors()

    val autoColorTracker =
        remember {
            object {
                var key: Boolean? = null
            }
        }
    SideEffect {
        if (autoColorTracker.key != formState.shouldAutoSelectColor) {
            autoColorTracker.key = formState.shouldAutoSelectColor
            if (formState.shouldAutoSelectColor && formState.selectedColorKey == null) {
                val existingColors =
                    when (formState.selectedTab) {
                        HabitSheetTab.HABIT -> {
                            habits.mapNotNull {
                                it.colorKey?.let { key -> resolveColor(key, colorScheme, isDarkTheme) }
                            }
                        }

                        HabitSheetTab.HABIT_CHAIN -> {
                            habitChains.mapNotNull {
                                it.colorKey?.let { key -> resolveColor(key, colorScheme, isDarkTheme) }
                            }
                        }
                    }
                val availableOptions = materialYouColors + getMonochromeColor() + pastelColors
                if (availableOptions.isNotEmpty()) {
                    val selectedColor = selectRandomColor(availableOptions, isDarkTheme, existingColors)
                    resolveColorToKey(selectedColor, colorScheme, isDarkTheme)?.let {
                        autoSelectedColor = it
                        currentOnSetColorKey(it)
                    }
                }
            }
        }
    }

    val autoIconTracker =
        remember {
            object {
                var key: Triple<String, Boolean, Boolean>? = null
            }
        }
    SideEffect {
        val nextKey = Triple(title, formState.shouldAutoSelectIcon, chainHabitEditor == null)
        if (autoIconTracker.key != nextKey) {
            autoIconTracker.key = nextKey
            val shouldSuggest =
                chainHabitEditor == null &&
                    formState.shouldAutoSelectIcon &&
                    formState.selectedIcon == null &&
                    title.isNotBlank()
            if (shouldSuggest) {
                TempoIcon.suggestIcon(title, context)?.let {
                    autoSelectedIcon = it.iconName
                    currentOnSetIcon(it.iconName)
                }
            }
        }
    }

    val childAutoIconTracker =
        remember {
            object {
                var key: Pair<String, Boolean?>? = null
            }
        }
    SideEffect {
        val nextKey = childTitle to chainHabitEditor?.shouldAutoSelectIcon
        if (childAutoIconTracker.key != nextKey) {
            childAutoIconTracker.key = nextKey
            val shouldSuggest =
                chainHabitEditor?.shouldAutoSelectIcon == true &&
                    chainHabitEditor.icon == null &&
                    childTitle.isNotBlank()
            if (shouldSuggest) {
                TempoIcon.suggestIcon(childTitle, context)?.let { currentOnSetIcon(it.iconName) }
            }
        }
    }

    LaunchedEffect(editorKey) {
        if (formState.editingHabit == null && formState.editingHabitChain == null && chainHabitEditor == null) {
            titleFocusRequester.requestFocus()
        }
    }
    LaunchedEffect(childKey) {
        if (chainHabitEditor != null &&
            chainHabitEditor.editingHabit == null &&
            chainHabitEditor.editingDraftTempId == null
        ) {
            childFocusRequester.requestFocus()
        }
    }

    val editingHabitSnapshot =
        remember(formState.editingHabit) {
            formState.editingHabit?.let {
                HabitFormSnapshot(
                    title = it.title,
                    description = it.description,
                    icon = it.icon,
                    colorKey = it.colorKey,
                    repeatDays = it.repeatDays,
                    reminderDate = it.reminderDate,
                    habitType = it.habitType,
                )
            }
        }
    val managesChainMembersImmediately = chainHostActions != null
    val editingChainSnapshot =
        remember(formState.editingHabitChain, managesChainMembersImmediately) {
            formState.editingHabitChain?.let {
                ChainFormSnapshot(
                    title = it.title,
                    description = it.description,
                    habitIds = if (managesChainMembersImmediately) emptyList() else it.habitIds,
                    icon = it.icon,
                    colorKey = it.colorKey,
                    repeatDays = it.repeatDays,
                    periodicReminder = it.periodicReminder,
                )
            }
        }
    val initialSnapshot: Any? =
        when (formState.selectedTab) {
            HabitSheetTab.HABIT -> editingHabitSnapshot
            HabitSheetTab.HABIT_CHAIN -> editingChainSnapshot
        }
    val initialChildSnapshot =
        remember(childKey) {
            when {
                chainHabitEditor?.editingHabit != null -> {
                    val h = chainHabitEditor.editingHabit
                    HabitFormSnapshot(h.title, h.description, h.icon, h.colorKey, null, null, HabitType.BUILD)
                }

                chainHabitEditor?.editingDraftTempId != null -> {
                    HabitFormSnapshot(
                        chainHabitEditor.title,
                        chainHabitEditor.description,
                        chainHabitEditor.icon,
                        formState.selectedColorKey,
                        null,
                        null,
                        HabitType.BUILD,
                    )
                }

                else -> {
                    null
                }
            }
        }

    val hasParentUnsavedChanges =
        computeParentUnsavedChanges(
            formState = formState,
            editingHabitSnapshot = editingHabitSnapshot,
            editingChainSnapshot = editingChainSnapshot,
            title = title,
            isDescriptionDirty = isDescriptionDirty,
            selectedHabitIds =
                if (editingChainSnapshot != null && managesChainMembersImmediately) {
                    emptyList()
                } else {
                    effectiveExistingIds
                },
            hasDraftHabits = formState.draftHabits.isNotEmpty(),
            autoSelectedColor = autoSelectedColor,
            autoSelectedIcon = autoSelectedIcon,
        )
    val hasChildUnsavedChanges =
        computeChildUnsavedChanges(
            editor = displayChainHabitEditor,
            initialSnapshot = initialChildSnapshot,
            title = childTitle,
            isDescriptionDirty = isChildDescriptionDirty,
        )

    val isEditingHabit = formState.selectedTab == HabitSheetTab.HABIT && formState.editingHabit != null
    val isEditingHabitChain = formState.selectedTab == HabitSheetTab.HABIT_CHAIN && formState.editingHabitChain != null
    val canAutosaveParent =
        (isEditingHabit && onAutoSaveHabit != null) ||
            (isEditingHabitChain && onAutoSaveHabitChain != null)
    val parentAutoSaveEnabled = canAutosaveParent && activeDetailPane == null
    val isEditingChild =
        chainHabitEditor != null &&
            (chainHabitEditor.editingHabit != null || chainHabitEditor.editingDraftTempId != null)
    val childAutoSaveEnabled = isEditingChild && chainHostActions != null

    val autosaveController = rememberEditorAutosaveController(initialSnapshot = initialSnapshot, key = editorKey)
    val childAutosaveController =
        rememberEditorAutosaveController(initialSnapshot = initialChildSnapshot, key = childKey)

    val buildParentSnapshot: () -> Any = {
        if (formState.selectedTab == HabitSheetTab.HABIT) {
            HabitFormSnapshot(
                title = title,
                description = descriptionState.value.text,
                icon = formState.selectedIcon,
                colorKey = formState.selectedColorKey,
                repeatDays = formState.selectedRepeatDays,
                reminderDate = formState.reminderDate,
                habitType = formState.selectedHabitType,
            )
        } else {
            ChainFormSnapshot(
                title = title,
                description = descriptionState.value.text,
                habitIds = if (managesChainMembersImmediately) emptyList() else effectiveExistingIds,
                icon = formState.selectedIcon,
                colorKey = formState.selectedColorKey,
                repeatDays = formState.selectedRepeatDays,
                periodicReminder = formState.reminderDate,
            )
        }
    }
    val dispatchParentAutosave: (Any) -> Unit = { snapshot ->
        when (snapshot) {
            is HabitFormSnapshot -> {
                onAutoSaveHabit?.invoke(snapshot.title, snapshot.description)
            }

            is ChainFormSnapshot -> {
                onAutoSaveHabitChain?.invoke(snapshot.title, snapshot.description, effectiveExistingIds)
            }
        }
    }
    val isParentSaveable: (Any) -> Boolean = { snapshot ->
        when (snapshot) {
            is HabitFormSnapshot -> snapshot.title.isNotBlank()
            is ChainFormSnapshot -> snapshot.title.isNotBlank()
            else -> false
        }
    }
    val flushParentAutosave: () -> Unit = {
        if (canAutosaveParent) {
            val snapshot = buildParentSnapshot()
            if (isParentSaveable(snapshot)) {
                autosaveController.trySave(snapshot, isSaveable = isParentSaveable, onSave = dispatchParentAutosave)
            }
        }
    }

    val buildChildSnapshot: () -> HabitFormSnapshot = {
        HabitFormSnapshot(
            title = childTitle,
            description = childDescriptionState.value.text,
            icon = chainHabitEditor?.icon,
            colorKey = formState.selectedColorKey,
            repeatDays = null,
            reminderDate = null,
            habitType = HabitType.BUILD,
        )
    }
    val flushChildAutosave: () -> Unit = {
        val hostActions = chainHostActions
        if (isEditingChild && hostActions != null) {
            val snapshot = buildChildSnapshot()
            if (snapshot.title.isNotBlank()) {
                childAutosaveController.trySave(
                    snapshot,
                    isSaveable = { it.title.isNotBlank() },
                    onSave = { hostActions.onSaveChainHabit(it.title, it.description, true) },
                )
            }
        }
    }

    DebouncedSnapshotEffect(
        enabled = parentAutoSaveEnabled,
        key = editorKey,
        debounceMillis = EDITOR_AUTO_SAVE_DEBOUNCE_MS,
        snapshotProvider = buildParentSnapshot,
        onSnapshot = { autosaveController.trySave(it, isSaveable = isParentSaveable, onSave = dispatchParentAutosave) },
    )
    DebouncedSnapshotEffect(
        enabled = childAutoSaveEnabled,
        key = childKey,
        debounceMillis = EDITOR_AUTO_SAVE_DEBOUNCE_MS,
        snapshotProvider = buildChildSnapshot,
        onSnapshot = { snapshot ->
            childAutosaveController.trySave(
                snapshot,
                isSaveable = { it.title.isNotBlank() },
                onSave = { chainHostActions?.onSaveChainHabit(it.title, it.description, true) },
            )
        },
    )

    val onReturnToParentChain: () -> Unit = {
        if (chainHabitEditor != null) {
            flushChildAutosave()
            chainHostActions?.onReturnToParentChain()
        } else {
            isAddHabitPickerVisible = false
        }
    }
    val onSheetDismissRequest: () -> Unit = {
        if (chainHabitEditor != null) {
            flushChildAutosave()
        } else {
            flushParentAutosave()
        }
        onDismiss()
    }
    val hasUnsavedChangesForSheet =
        computeSheetHasUnsavedChanges(
            isEditingEntity = isEditingHabit || isEditingHabitChain,
            parentAutoSaveEnabled = parentAutoSaveEnabled,
            title = title,
            hasParentUnsavedChanges = hasParentUnsavedChanges,
            chainHabitEditor = chainHabitEditor,
            isEditingChild = isEditingChild,
            childTitle = childTitle,
            hasChildUnsavedChanges = hasChildUnsavedChanges,
        )
    val activeFocusState = if (chainHabitEditor != null) childFocusState else parentFocusState

    TempoModalBottomSheet(
        onDismissRequest = onSheetDismissRequest,
        modifier =
            modifier.onPreviewKeyEvent { keyEvent ->
                if (activeDetailPane != null && isReturnShortcut(keyEvent)) {
                    onReturnToParentChain()
                    true
                } else {
                    false
                }
            },
        hasUnsavedChanges = hasUnsavedChangesForSheet,
        adaptivePlacement = true,
        placement = placement,
        dismissRequestKey = dismissRequestKey,
    ) { onRequestDismiss ->
        val focusManager = LocalFocusManager.current
        val isDockedPane = (placement ?: rememberSheetPlacement()) == SheetPlacement.DockedPane

        val addExistingHabit: (Long) -> Unit = { habitId ->
            if (chainHostActions != null) {
                chainHostActions.onAddExistingHabitToChain(habitId, title, descriptionState.value.text)
            } else if (habitId !in selectedHabitIds) {
                selectedHabitIds = selectedHabitIds + habitId
            }
        }
        val removeMember: (ChainMemberRef) -> Unit = { member ->
            if (chainHostActions != null) {
                chainHostActions.onRemoveChainMember(member, title, descriptionState.value.text)
            } else if (member is ChainMemberRef.Existing) {
                selectedHabitIds = selectedHabitIds - member.habitId
            }
        }
        val openNewChainHabit: () -> Unit = {
            flushParentAutosave()
            chainHostActions?.onOpenNewChainHabit(title, descriptionState.value.text)
        }
        val editingChainId = formState.editingHabitChain?.id
        val habitIdsInOtherChains =
            remember(habitChains, editingChainId) {
                habitChains
                    .asSequence()
                    .filter { it.id != editingChainId }
                    .flatMap { it.habitIds.asSequence() }
                    .toSet()
            }
        val membersActions =
            HabitChainMembersActions(
                onAddClick = {
                    val availableBuildHabits =
                        habits.filter {
                            it.habitType == HabitType.BUILD &&
                                it.id !in effectiveExistingIds &&
                                it.id !in habitIdsInOtherChains
                        }
                    if (availableBuildHabits.isNotEmpty()) {
                        pickerCandidateIds = availableBuildHabits.map { it.id }
                        isAddHabitPickerVisible = true
                    } else {
                        openNewChainHabit()
                    }
                },
                onOpenHabit = { habit ->
                    flushParentAutosave()
                    chainHostActions?.onOpenChainHabit(habit, title, descriptionState.value.text)
                },
                onOpenDraftHabit = { tempId ->
                    chainHostActions?.onOpenDraftHabit(tempId, title, descriptionState.value.text)
                },
                onRemoveMember = removeMember,
                onReorderMembers = { from, to ->
                    if (chainHostActions != null) {
                        chainHostActions.onReorderChainMembers(from, to, title, descriptionState.value.text)
                    } else if (from in selectedHabitIds.indices && to in selectedHabitIds.indices) {
                        val copy = selectedHabitIds.toMutableList()
                        copy.add(to, copy.removeAt(from))
                        selectedHabitIds = copy
                    }
                },
                onToggleHabitCompletion = onToggleHabitCompletion,
            )
        val pickerCandidateHabits =
            remember(habits, pickerCandidateIds, habitIdsInOtherChains) {
                val habitsById = habits.associateBy { it.id }
                pickerCandidateIds
                    .filterNot { it in habitIdsInOtherChains }
                    .mapNotNull { id -> habitsById[id] }
            }

        val parentScrollState = remember(editorKey) { ScrollState(0) }
        EditorSlideContainer(
            isDetailVisible = activeDetailPane != null,
            predictiveBackEnabled =
                (chainHabitEditor != null && chainHabitEditor.enteredFromChain) || isAddHabitPickerVisible,
            isDockedPane = isDockedPane,
            onReturnToParent = onReturnToParentChain,
            modifier = Modifier.weight(1f, fill = isDockedPane),
            parentContent = {
                val onFooterConfirm: () -> Unit = {
                    isTitleError = title.isBlank()
                    if (!isTitleError) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        when (formState.selectedTab) {
                            HabitSheetTab.HABIT -> {
                                onConfirmHabit(title, descriptionState.value.text)
                            }

                            HabitSheetTab.HABIT_CHAIN -> {
                                onConfirmHabitChain(title, descriptionState.value.text, effectiveExistingIds)
                            }
                        }
                    }
                }
                EditorSheetLayout(
                    pinFooter = formState.editingHabit == null && formState.editingHabitChain == null,
                    placement = placement,
                    scrollState = parentScrollState,
                    footer = {
                        HabitBottomSheetFooter(
                            selectedTab = formState.selectedTab,
                            editingHabit = formState.editingHabit != null,
                            editingHabitChain = formState.editingHabitChain != null,
                            memberCount = effectiveChainMembers.size,
                            title = title,
                            hasUnsavedChanges = hasParentUnsavedChanges,
                            autoSaveEnabled = parentAutoSaveEnabled,
                            onDeleteHabit = onDeleteHabit,
                            onDeleteHabitChain = onDeleteHabitChain,
                            onRequestDismiss = onRequestDismiss,
                            onConfirmClick = onFooterConfirm,
                        )
                    },
                ) {
                    HabitBottomSheetBody(
                        descriptionState = descriptionState,
                        state =
                            HabitBottomSheetBodyState(
                                formState = formState,
                                selectedDate = selectedDate,
                                habits = habits,
                                title = title,
                                selectedHabitIds = effectiveExistingIds,
                                isTitleError = isTitleError,
                                isHabitInChain = isHabitInChain,
                                formattedReminder = formattedReminder,
                                colorScheme = colorScheme,
                                isDarkTheme = isDarkTheme,
                                vacationPeriods = vacationPeriods,
                                isVacationModeActive = isVacationModeActive,
                                chainMembers = effectiveChainMembers,
                            ),
                        actions =
                            HabitBottomSheetBodyActions(
                                onSelectTab = onSelectTab,
                                onSetHabitType = onSetHabitType,
                                onTitleChanged = { newValue ->
                                    val edited = resolveEditorTitleEdit(newValue, title)
                                    if (edited == null) {
                                        focusManager.clearFocus()
                                    } else {
                                        title = edited
                                        isTitleError = edited.isBlank()
                                        onClearErrors()
                                    }
                                },
                                onDescriptionChanged = {
                                    updateDescription(it)
                                    isDescriptionDirty = descriptionState.value.text != initialDescription
                                    onClearErrors()
                                },
                                onSetIcon = onSetIcon,
                                onClearIcon = onClearIcon,
                                onSetColorKey = onSetColorKey,
                                onClearColor = onClearColor,
                                onSetRepeatDays = onSetRepeatDays,
                                onSetReminderClicked = onSetReminderClicked,
                                onClearReminder = onClearReminder,
                                onToggleHabitCompletion = onToggleHabitCompletion,
                                chainMembersActions = membersActions,
                            ),
                        focusConfig =
                            HabitBottomSheetFocusConfig(
                                titleFocusRequester = titleFocusRequester,
                                focusState = parentFocusState,
                                clearEditorFocus = { focusManager.clearFocus() },
                            ),
                    )
                }
            },
            detailContent = {
                val detailPaneModifier =
                    Modifier.fillMaxWidth().then(if (isDockedPane) Modifier.fillMaxHeight() else Modifier)
                val parentChainLabel = title.ifBlank { formState.editingHabitChain?.title.orEmpty() }
                val effectiveColorKey = formState.selectedColorKey ?: formState.editingHabitChain?.colorKey
                AnimatedContent(
                    targetState = displayDetailPane,
                    transitionSpec = {
                        slideInHorizontally(
                            tween(CHAIN_DETAIL_TRANSITION_MS, easing = FastOutSlowInEasing),
                        ) { it } togetherWith
                            slideOutHorizontally(
                                tween(CHAIN_DETAIL_TRANSITION_MS, easing = FastOutSlowInEasing),
                            ) { -it }
                    },
                    modifier = detailPaneModifier,
                    label = "chain_detail_pane_switch",
                ) { pane ->
                    Column(modifier = detailPaneModifier) {
                        when (pane) {
                            ChainDetailPane.PICKER -> {
                                HabitChainAddPickerPane(
                                    state =
                                        ChainAddPickerState(
                                            parentChainTitle = parentChainLabel,
                                            candidateHabits = pickerCandidateHabits,
                                            linkedHabitIds = effectiveExistingIds.toSet(),
                                            chainColorKey = effectiveColorKey,
                                            isPersistedChain = isEditingHabitChain,
                                            colorScheme = colorScheme,
                                            isDarkTheme = isDarkTheme,
                                            placement = placement,
                                        ),
                                    actions =
                                        ChainAddPickerActions(
                                            onBack = { isAddHabitPickerVisible = false },
                                            onCreateNewHabit = openNewChainHabit,
                                            onToggleHabit = { habitId, isLinked ->
                                                if (isLinked) {
                                                    removeMember(ChainMemberRef.Existing(habitId))
                                                } else {
                                                    addExistingHabit(habitId)
                                                }
                                            },
                                        ),
                                )
                            }

                            ChainDetailPane.HABIT_EDITOR -> {
                                val activeEditor = displayChainHabitEditor ?: return@Column
                                val onChildDelete: (() -> Unit)? =
                                    when {
                                        activeEditor.editingHabit != null && chainHostActions != null -> {
                                            { chainHostActions.onDeleteChainHabit(activeEditor.editingHabit) }
                                        }

                                        activeEditor.editingDraftTempId != null && chainHostActions != null -> {
                                            { chainHostActions.onDeleteDraftHabit(activeEditor.editingDraftTempId) }
                                        }

                                        else -> {
                                            null
                                        }
                                    }
                                val onFooterDismissClick: () -> Unit = {
                                    if (activeEditor.enteredFromChain) onReturnToParentChain() else onRequestDismiss()
                                }
                                ChainHabitDetailPane(
                                    state =
                                        ChainHabitPaneState(
                                            editor = activeEditor,
                                            parentChainTitle = parentChainLabel,
                                            chainColorKey = effectiveColorKey,
                                            title = childTitle,
                                            descriptionState = childDescriptionState,
                                            isTitleError = isChildTitleError,
                                            hasUnsavedChanges = hasChildUnsavedChanges,
                                            selectedDate = selectedDate,
                                            vacationPeriods = vacationPeriods,
                                            colorScheme = colorScheme,
                                            isDarkTheme = isDarkTheme,
                                            placement = placement,
                                        ),
                                    actions =
                                        ChainHabitPaneActions(
                                            onHeaderBackClick = onReturnToParentChain,
                                            onFooterDismissClick = onFooterDismissClick,
                                            onTitleChanged = { newValue ->
                                                val edited = resolveEditorTitleEdit(newValue, childTitle)
                                                if (edited == null) {
                                                    focusManager.clearFocus()
                                                } else {
                                                    childTitle = edited
                                                    isChildTitleError = edited.isBlank()
                                                    onClearErrors()
                                                }
                                            },
                                            onDescriptionChanged = {
                                                updateChildDescription(it)
                                                isChildDescriptionDirty =
                                                    childDescriptionState.value.text != initialChildDescription
                                                onClearErrors()
                                            },
                                            onSetIcon = onSetIcon,
                                            onClearIcon = onClearIcon,
                                            onConfirm = {
                                                isChildTitleError = childTitle.isBlank()
                                                if (!isChildTitleError) {
                                                    chainHostActions?.onSaveChainHabit(
                                                        childTitle,
                                                        childDescriptionState.value.text,
                                                        false,
                                                    )
                                                }
                                            },
                                            onDelete = onChildDelete,
                                            onToggleHabitCompletion = onToggleHabitCompletion,
                                            clearFocus = { focusManager.clearFocus() },
                                        ),
                                    titleFocusRequester = childFocusRequester,
                                    focusState = childFocusState,
                                )
                            }

                            null -> {}
                        }
                    }
                }
            },
        )
        // Registered after EditorSlideContainer so it runs first and closes IME before peeking back.
        EditorBackHandler(focusState = activeFocusState)
    }
}

private enum class ChainDetailPane { PICKER, HABIT_EDITOR }

private const val CHAIN_DETAIL_TRANSITION_MS = 280

private fun isReturnShortcut(keyEvent: KeyEvent): Boolean =
    keyEvent.type == KeyEventType.KeyDown &&
        keyEvent.isAltPressed &&
        keyEvent.key == Key.DirectionLeft

private fun computeParentUnsavedChanges(
    formState: RoutinesContract.HabitFormState,
    editingHabitSnapshot: HabitFormSnapshot?,
    editingChainSnapshot: ChainFormSnapshot?,
    title: String,
    isDescriptionDirty: Boolean,
    selectedHabitIds: List<Long>,
    hasDraftHabits: Boolean,
    autoSelectedColor: String?,
    autoSelectedIcon: String?,
): Boolean =
    when (formState.selectedTab) {
        HabitSheetTab.HABIT -> {
            hasHabitUnsavedChanges(
                formState = formState,
                snapshot = editingHabitSnapshot,
                title = title,
                isDescriptionDirty = isDescriptionDirty,
                autoSelectedColor = autoSelectedColor,
                autoSelectedIcon = autoSelectedIcon,
            )
        }

        HabitSheetTab.HABIT_CHAIN -> {
            hasChainUnsavedChanges(
                formState = formState,
                snapshot = editingChainSnapshot,
                title = title,
                isDescriptionDirty = isDescriptionDirty,
                selectedHabitIds = selectedHabitIds,
                hasDraftHabits = hasDraftHabits,
                autoSelectedColor = autoSelectedColor,
                autoSelectedIcon = autoSelectedIcon,
            )
        }
    }

private fun hasHabitUnsavedChanges(
    formState: RoutinesContract.HabitFormState,
    snapshot: HabitFormSnapshot?,
    title: String,
    isDescriptionDirty: Boolean,
    autoSelectedColor: String?,
    autoSelectedIcon: String?,
): Boolean =
    if (snapshot == null) {
        listOf(
            title.isNotBlank(),
            isDescriptionDirty,
            formState.selectedIcon != autoSelectedIcon,
            formState.selectedColorKey != autoSelectedColor,
            formState.selectedRepeatDays != null,
            formState.reminderDate != null,
            formState.selectedHabitType != HabitType.BUILD,
        ).any { it }
    } else {
        listOf(
            title != snapshot.title,
            isDescriptionDirty,
            formState.selectedIcon != snapshot.icon,
            formState.selectedColorKey != snapshot.colorKey,
            formState.selectedRepeatDays != snapshot.repeatDays,
            formState.reminderDate != snapshot.reminderDate,
            formState.selectedHabitType != snapshot.habitType,
        ).any { it }
    }

private fun hasChainUnsavedChanges(
    formState: RoutinesContract.HabitFormState,
    snapshot: ChainFormSnapshot?,
    title: String,
    isDescriptionDirty: Boolean,
    selectedHabitIds: List<Long>,
    hasDraftHabits: Boolean,
    autoSelectedColor: String?,
    autoSelectedIcon: String?,
): Boolean =
    if (snapshot == null) {
        listOf(
            title.isNotBlank(),
            isDescriptionDirty,
            selectedHabitIds.isNotEmpty(),
            hasDraftHabits,
            formState.selectedIcon != autoSelectedIcon,
            formState.selectedColorKey != autoSelectedColor,
            formState.selectedRepeatDays != null,
            formState.reminderDate != null,
        ).any { it }
    } else {
        listOf(
            title != snapshot.title,
            isDescriptionDirty,
            selectedHabitIds != snapshot.habitIds,
            hasDraftHabits,
            formState.selectedIcon != snapshot.icon,
            formState.selectedColorKey != snapshot.colorKey,
            formState.selectedRepeatDays != snapshot.repeatDays,
            formState.reminderDate != snapshot.periodicReminder,
        ).any { it }
    }

private fun computeChildUnsavedChanges(
    editor: RoutinesContract.ChainHabitEditorState?,
    initialSnapshot: HabitFormSnapshot?,
    title: String,
    isDescriptionDirty: Boolean,
): Boolean {
    if (editor == null) return false
    return if (initialSnapshot == null) {
        title.isNotBlank() || isDescriptionDirty || editor.icon != null
    } else {
        title != initialSnapshot.title || isDescriptionDirty || editor.icon != initialSnapshot.icon
    }
}

private fun computeSheetHasUnsavedChanges(
    isEditingEntity: Boolean,
    parentAutoSaveEnabled: Boolean,
    title: String,
    hasParentUnsavedChanges: Boolean,
    chainHabitEditor: RoutinesContract.ChainHabitEditorState?,
    isEditingChild: Boolean,
    childTitle: String,
    hasChildUnsavedChanges: Boolean,
): Boolean =
    when {
        !isEditingEntity -> hasParentUnsavedChanges || (chainHabitEditor != null && hasChildUnsavedChanges)
        chainHabitEditor != null && isEditingChild -> !canAutosaveEditorTitle(childTitle)
        chainHabitEditor != null -> hasChildUnsavedChanges
        parentAutoSaveEnabled && canAutosaveEditorTitle(title) -> false
        else -> hasParentUnsavedChanges
    }
