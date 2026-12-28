package com.mandrecode.tempo.features.tasks.presentation.components

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.domain.model.DayOfWeek
import com.mandrecode.tempo.core.domain.model.MonthDayOption
import com.mandrecode.tempo.core.domain.model.Periodicity
import com.mandrecode.tempo.core.domain.model.Priority
import com.mandrecode.tempo.core.ui.adaptive.SheetPlacement
import com.mandrecode.tempo.core.ui.adaptive.rememberSheetPlacement
import com.mandrecode.tempo.core.ui.components.HandleReminderPermissions
import com.mandrecode.tempo.core.ui.components.TempoDatePickerDialog
import com.mandrecode.tempo.core.ui.components.TempoModalBottomSheet
import com.mandrecode.tempo.core.ui.components.TempoTimePickerDialog
import com.mandrecode.tempo.core.ui.editor.EDITOR_AUTO_SAVE_DEBOUNCE_MS
import com.mandrecode.tempo.core.ui.editor.EditorSheetLayout
import com.mandrecode.tempo.core.ui.editor.EditorSlideBackHeader
import com.mandrecode.tempo.core.ui.editor.EditorSlideContainer
import com.mandrecode.tempo.core.ui.editor.canAutosaveEditorTitle
import com.mandrecode.tempo.core.ui.editor.editorSaveableKey
import com.mandrecode.tempo.core.ui.editor.rememberEditorAutosaveController
import com.mandrecode.tempo.core.ui.editor.resolveEditorTitleEdit
import com.mandrecode.tempo.core.ui.util.DebouncedSnapshotEffect
import com.mandrecode.tempo.core.ui.util.DescriptionEditorState
import com.mandrecode.tempo.core.ui.util.IncrementalLinkVisualTransformation
import com.mandrecode.tempo.features.tasks.domain.model.Category
import com.mandrecode.tempo.features.tasks.domain.model.NO_CATEGORY_ID
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.model.TaskSection
import com.mandrecode.tempo.features.tasks.presentation.TasksContract
import com.mandrecode.tempo.infrastructure.permissions.hasNotificationPermissions
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.format.FormatStringsInDatetimeFormats
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

internal const val TASK_SHEET_PARENT_PILL_TEST_TAG = "task_sheet_parent_pill"

@OptIn(ExperimentalMaterial3Api::class, FormatStringsInDatetimeFormats::class)
@Composable
internal fun TaskBottomSheetContent(
    categories: List<Category>,
    selectedCategoryIdFromFilter: Long?,
    formState: TasksContract.TaskFormState,
    onSetPriority: (Priority) -> Unit,
    onClearPriority: () -> Unit,
    onSetReminder: (Int, Int, Int, Int, Int) -> Unit,
    onClearReminder: () -> Unit,
    onSetPeriodicity: (Periodicity) -> Unit,
    onClearPeriodicity: () -> Unit,
    onSetPeriodicityInterval: (Int) -> Unit,
    onSetRepeatDays: (Set<DayOfWeek>?) -> Unit,
    onSetMonthDayOption: (MonthDayOption?) -> Unit,
    onDismiss: () -> Unit,
    onClearErrors: () -> Unit,
    onConfirm: (title: String, description: String, categoryId: Long) -> Unit,
    modifier: Modifier = Modifier,
    onAutoSave: ((title: String, description: String, categoryId: Long) -> Unit)? = null,
    task: Task? = null,
    onDelete: (() -> Unit)? = null,
    onShare: ((title: String, description: String) -> Unit)? = null,
    onToggleCompletion: ((Task) -> Unit)? = null,
    placement: SheetPlacement? = null,
    dismissRequestKey: Int = 0,
    attachmentActions: TaskAttachmentActions? = null,
    sectionsByCategory: Map<Long, List<TaskSection>> = emptyMap(),
    onSelectSection: (Long?) -> Unit = {},
    onSetPeriodicityEndDate: (LocalDate?) -> Unit = {},
    subtasks: List<Task> = emptyList(),
    subtaskHostActions: TaskSheetSubtaskHostActions? = null,
    isMetadataExpanded: Boolean = true,
    onMetadataExpandedChange: (Boolean) -> Unit = {},
) {
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val editingTargetId = task?.id
    val editorKey =
        remember(formState.editorSessionId, editingTargetId) {
            editorSaveableKey(formState.editorSessionId, editingTargetId)
        }
    var taskTitle by
        rememberSaveable(editorKey) {
            mutableStateOf(task?.title ?: formState.draftTitle)
        }
    val initialDescription = remember(editorKey) { task?.description ?: formState.draftDescription }
    var savedDescription by
        rememberSaveable(editorKey, stateSaver = TextFieldValue.Saver) {
            mutableStateOf(TextFieldValue(initialDescription))
        }
    val descriptionState = remember(editorKey) { DescriptionEditorState(savedDescription) }
    val descriptionLinkVisualTransformation = rememberLinkStyling(descriptionState)
    val updateDescription: (TextFieldValue) -> Unit = { value ->
        descriptionLinkVisualTransformation.update(value.text)
        savedDescription = value
        descriptionState.update(value)
    }
    var isDescriptionDirty by rememberSaveable(editorKey) { mutableStateOf(false) }

    val defaultCategoryId =
        categories.firstOrNull { it.isDefault }?.id ?: categories.firstOrNull()?.id ?: NO_CATEGORY_ID
    val initialCategoryId =
        when {
            task != null -> {
                task.categoryId
            }

            formState.draftCategoryId != null -> {
                formState.draftCategoryId
            }

            selectedCategoryIdFromFilter != null && selectedCategoryIdFromFilter != defaultCategoryId -> {
                selectedCategoryIdFromFilter
            }

            else -> {
                defaultCategoryId
            }
        }
    var selectedCategoryId by
        rememberSaveable(editorKey, selectedCategoryIdFromFilter, defaultCategoryId) {
            mutableLongStateOf(initialCategoryId)
        }
    var isTitleError by remember(editorKey) { mutableStateOf(false) }

    // Active subtask pane state (frozen while sliding back to parent so exit never blanks).
    val subtaskEditor = formState.subtaskEditor
    var lastSubtaskEditor by remember(editorKey) { mutableStateOf(subtaskEditor) }
    if (subtaskEditor != null) {
        lastSubtaskEditor = subtaskEditor
    }
    val displaySubtaskEditor = subtaskEditor ?: lastSubtaskEditor
    val subtaskKey =
        remember(
            displaySubtaskEditor?.editorSessionId,
            displaySubtaskEditor?.editingSubtask?.id,
            displaySubtaskEditor?.editingDraftTempId,
        ) {
            displaySubtaskEditor?.let {
                "sub:${it.editorSessionId}:${it.editingSubtask?.id ?: it.editingDraftTempId ?: "new"}"
            } ?: "none"
        }
    var subtaskTitle by rememberSaveable(subtaskKey) { mutableStateOf(displaySubtaskEditor?.title.orEmpty()) }
    val initialSubtaskDescription = remember(subtaskKey) { displaySubtaskEditor?.description.orEmpty() }
    var savedSubtaskDescription by
        rememberSaveable(subtaskKey, stateSaver = TextFieldValue.Saver) {
            mutableStateOf(TextFieldValue(initialSubtaskDescription))
        }
    val subtaskDescriptionState = remember(subtaskKey) { DescriptionEditorState(savedSubtaskDescription) }
    val subtaskLinkVisualTransformation = rememberLinkStyling(subtaskDescriptionState)
    val updateSubtaskDescription: (TextFieldValue) -> Unit = { value ->
        subtaskLinkVisualTransformation.update(value.text)
        savedSubtaskDescription = value
        subtaskDescriptionState.update(value)
    }
    var isSubtaskDescriptionDirty by rememberSaveable(subtaskKey) { mutableStateOf(false) }
    var isSubtaskTitleError by remember(subtaskKey) { mutableStateOf(false) }

    val parentFocusRequester = remember { FocusRequester() }
    val subtaskFocusRequester = remember { FocusRequester() }
    val parentFocusState = remember { TaskEditorFocusState() }
    val subtaskFocusState = remember { TaskEditorFocusState() }

    val activeReminderDate: LocalDateTime? = subtaskEditor?.reminderDate ?: formState.reminderDate
    val parentFormattedReminder = rememberFormattedDateTime(formState.reminderDate)
    val subtaskFormattedReminder = rememberFormattedDateTime(displaySubtaskEditor?.reminderDate)
    val activeTaskIsCompleted =
        if (subtaskEditor != null) {
            subtaskEditor.editingSubtask?.isCompleted == true
        } else {
            task?.isCompleted == true
        }

    var showPermissionCheck by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var tempSelectedDate by remember { mutableStateOf<LocalDate?>(null) }

    val onSetReminderClicked: () -> Unit = {
        if (!activeTaskIsCompleted) {
            showPermissionCheck = true
        }
    }

    ReminderPickerDialogs(
        showDatePicker = showDatePicker,
        showTimePicker = showTimePicker,
        showPermissionCheck = showPermissionCheck,
        currentReminder = activeReminderDate,
        tempSelectedDate = tempSelectedDate,
        onPickDate = { date ->
            tempSelectedDate = date
            showDatePicker = false
            showTimePicker = true
        },
        onDismissDatePicker = { showDatePicker = false },
        onPickTime = { dateToUse, hour, minute ->
            onSetReminder(dateToUse.year, dateToUse.month.number, dateToUse.day, hour, minute)
            showTimePicker = false
            tempSelectedDate = null
        },
        onDismissTimePicker = {
            showTimePicker = false
            tempSelectedDate = null
        },
        onGrantPermission = {
            showDatePicker = true
            showPermissionCheck = false
        },
        onDismissPermission = { showPermissionCheck = false },
    )

    val currentOnClearReminder by rememberUpdatedState(onClearReminder)
    LaunchedEffect(task, subtaskEditor?.editingSubtask) {
        if ((task != null || subtaskEditor?.editingSubtask != null) && activeReminderDate != null) {
            if (!context.hasNotificationPermissions()) {
                currentOnClearReminder()
            }
        }
    }

    LaunchedEffect(editorKey) {
        if (task == null && subtaskEditor == null) {
            parentFocusRequester.requestFocus()
        }
    }
    LaunchedEffect(subtaskKey) {
        if (subtaskEditor != null && subtaskEditor.editingSubtask == null && subtaskEditor.editingDraftTempId == null) {
            subtaskFocusRequester.requestFocus()
        }
    }

    val taskSnapshot =
        remember(editorKey) {
            task?.let {
                TaskFormSnapshot(
                    title = it.title,
                    description = it.description,
                    categoryId = it.categoryId,
                    priority = it.priority,
                    reminderDate = it.reminderDate,
                    periodicity = it.periodicity,
                    periodicityInterval = it.periodicityInterval,
                    repeatDays = it.repeatDays,
                    monthDayOption = it.monthDayOption,
                    periodicityEndDate = it.periodicityEndDate,
                    sectionId = it.sectionId,
                )
            }
        }

    val subtaskSnapshot =
        remember(subtaskKey) {
            when {
                subtaskEditor?.editingSubtask != null -> {
                    val sub = subtaskEditor.editingSubtask
                    TaskFormSnapshot(
                        title = sub.title,
                        description = sub.description,
                        categoryId = sub.categoryId,
                        priority = sub.priority,
                        reminderDate = sub.reminderDate,
                        periodicity = null,
                        periodicityInterval = 1,
                        repeatDays = null,
                        monthDayOption = null,
                        periodicityEndDate = null,
                        sectionId = null,
                    )
                }

                subtaskEditor?.editingDraftTempId != null -> {
                    TaskFormSnapshot(
                        title = subtaskEditor.title,
                        description = subtaskEditor.description,
                        categoryId = selectedCategoryId,
                        priority = subtaskEditor.priority,
                        reminderDate = subtaskEditor.reminderDate,
                        periodicity = null,
                        periodicityInterval = 1,
                        repeatDays = null,
                        monthDayOption = null,
                        periodicityEndDate = null,
                        sectionId = null,
                    )
                }

                else -> {
                    null
                }
            }
        }

    val hasParentUnsavedChanges =
        remember(
            taskSnapshot,
            taskTitle,
            isDescriptionDirty,
            selectedCategoryId,
            initialCategoryId,
            formState.priority,
            formState.reminderDate,
            formState.periodicity,
            formState.periodicityInterval,
            formState.repeatDays,
            formState.monthDayOption,
            formState.periodicityEndDate,
            formState.attachments,
            formState.sectionId,
            formState.draftSubtasks,
        ) {
            if (taskSnapshot == null) {
                taskTitle.isNotBlank() ||
                    isDescriptionDirty ||
                    formState.attachments.isNotEmpty() ||
                    formState.draftSubtasks.isNotEmpty() ||
                    selectedCategoryId != initialCategoryId ||
                    formState.priority != null ||
                    formState.reminderDate != null ||
                    formState.periodicity != null
            } else {
                taskTitle != taskSnapshot.title ||
                    isDescriptionDirty ||
                    selectedCategoryId != taskSnapshot.categoryId ||
                    formState.priority != taskSnapshot.priority ||
                    formState.reminderDate != taskSnapshot.reminderDate ||
                    formState.periodicity != taskSnapshot.periodicity ||
                    formState.periodicityInterval != taskSnapshot.periodicityInterval ||
                    formState.repeatDays != taskSnapshot.repeatDays ||
                    formState.monthDayOption != taskSnapshot.monthDayOption ||
                    formState.periodicityEndDate != taskSnapshot.periodicityEndDate ||
                    formState.sectionId != taskSnapshot.sectionId
            }
        }

    val isEditingTask = task != null
    val parentAutoSaveEnabled = isEditingTask && onAutoSave != null && subtaskEditor == null
    val isEditingPersistedSubtask = subtaskEditor?.editingSubtask != null
    val isEditingAnySubtask =
        subtaskEditor != null &&
            (subtaskEditor.editingSubtask != null || subtaskEditor.editingDraftTempId != null)
    val subtaskAutoSaveEnabled = isEditingAnySubtask && subtaskHostActions != null

    val autosaveController = rememberEditorAutosaveController(initialSnapshot = taskSnapshot, key = editorKey)
    val subtaskAutosaveController =
        rememberEditorAutosaveController(initialSnapshot = subtaskSnapshot, key = subtaskKey)

    val dispatchParentAutosave: (TaskFormSnapshot) -> Unit = { snapshot ->
        onAutoSave?.invoke(snapshot.title, snapshot.description, snapshot.categoryId)
    }
    val buildParentSnapshot: () -> TaskFormSnapshot = {
        TaskFormSnapshot(
            title = taskTitle,
            description = descriptionState.value.text,
            categoryId = selectedCategoryId,
            priority = formState.priority,
            reminderDate = formState.reminderDate,
            periodicity = formState.periodicity,
            periodicityInterval = formState.periodicityInterval,
            repeatDays = formState.repeatDays,
            monthDayOption = formState.monthDayOption,
            periodicityEndDate = formState.periodicityEndDate,
            sectionId = formState.sectionId,
        )
    }
    val flushParentAutosave: () -> Unit = {
        if (isEditingTask && onAutoSave != null) {
            val snapshot = buildParentSnapshot()
            if (snapshot.title.isNotBlank()) {
                autosaveController.trySave(
                    snapshot,
                    isSaveable = { it.title.isNotBlank() },
                    onSave = dispatchParentAutosave,
                )
            }
        }
    }

    val dispatchSubtaskAutosave: (TaskFormSnapshot) -> Unit = { snapshot ->
        subtaskHostActions?.onSaveSubtask(snapshot.title, snapshot.description, true)
    }
    val buildSubtaskSnapshot: () -> TaskFormSnapshot = {
        TaskFormSnapshot(
            title = subtaskTitle,
            description = subtaskDescriptionState.value.text,
            categoryId = task?.categoryId ?: selectedCategoryId,
            priority = subtaskEditor?.priority,
            reminderDate = subtaskEditor?.reminderDate,
            periodicity = null,
            periodicityInterval = 1,
            repeatDays = null,
            monthDayOption = null,
            periodicityEndDate = null,
            sectionId = null,
        )
    }
    val flushSubtaskAutosave: () -> Unit = {
        if (subtaskAutoSaveEnabled) {
            val snapshot = buildSubtaskSnapshot()
            if (snapshot.title.isNotBlank()) {
                subtaskAutosaveController.trySave(
                    snapshot,
                    isSaveable = { it.title.isNotBlank() },
                    onSave = dispatchSubtaskAutosave,
                )
            }
        }
    }

    DebouncedSnapshotEffect(
        enabled = parentAutoSaveEnabled,
        key = editorKey,
        debounceMillis = EDITOR_AUTO_SAVE_DEBOUNCE_MS,
        snapshotProvider = buildParentSnapshot,
        onSnapshot = { snapshot ->
            autosaveController.trySave(
                snapshot,
                isSaveable = { it.title.isNotBlank() },
                onSave = dispatchParentAutosave,
            )
        },
    )

    DebouncedSnapshotEffect(
        enabled = subtaskAutoSaveEnabled,
        key = subtaskKey,
        debounceMillis = EDITOR_AUTO_SAVE_DEBOUNCE_MS,
        snapshotProvider = buildSubtaskSnapshot,
        onSnapshot = { snapshot ->
            subtaskAutosaveController.trySave(
                snapshot,
                isSaveable = { it.title.isNotBlank() },
                onSave = dispatchSubtaskAutosave,
            )
        },
    )

    val onReturnToParent: () -> Unit = {
        flushSubtaskAutosave()
        subtaskHostActions?.onReturnToParent()
    }

    val onSheetDismissRequest: () -> Unit = {
        if (subtaskEditor != null) {
            flushSubtaskAutosave()
        } else {
            flushParentAutosave()
        }
        onDismiss()
    }

    val hasUnsavedChangesForSheet =
        computeSheetHasUnsavedChanges(
            isEditingTask = isEditingTask,
            parentAutoSaveEnabled = parentAutoSaveEnabled,
            taskTitle = taskTitle,
            hasParentUnsavedChanges = hasParentUnsavedChanges,
            subtaskEditor = subtaskEditor,
            isEditingPersistedSubtask = isEditingPersistedSubtask,
            isEditingAnySubtask = isEditingAnySubtask,
            subtaskTitle = subtaskTitle,
            isSubtaskDescriptionDirty = isSubtaskDescriptionDirty,
        )

    val onShareParentClick: (() -> Unit)? =
        if (isEditingTask && onShare != null) {
            {
                if (taskTitle.isNotBlank()) {
                    flushParentAutosave()
                    onShare(taskTitle, descriptionState.value.text)
                }
            }
        } else {
            null
        }
    val onShareSubtaskClick: (() -> Unit)? =
        if (isEditingPersistedSubtask && onShare != null) {
            {
                if (subtaskTitle.isNotBlank()) {
                    flushSubtaskAutosave()
                    onShare(subtaskTitle, subtaskDescriptionState.value.text)
                }
            }
        } else {
            null
        }

    val activeFocusState = if (subtaskEditor != null) subtaskFocusState else parentFocusState

    TempoModalBottomSheet(
        onDismissRequest = onSheetDismissRequest,
        modifier =
            modifier.onPreviewKeyEvent { keyEvent ->
                if (subtaskEditor != null && isReturnToParentShortcut(keyEvent)) {
                    onReturnToParent()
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

        EditorSlideContainer(
            isDetailVisible = subtaskEditor != null,
            predictiveBackEnabled = subtaskEditor != null && subtaskEditor.enteredFromParent,
            isDockedPane = isDockedPane,
            onReturnToParent = onReturnToParent,
            modifier = Modifier.weight(1f, fill = isDockedPane),
            parentContent = {
                val onFooterConfirm: () -> Unit = {
                    isTitleError = taskTitle.isBlank()
                    if (!isTitleError) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onConfirm(
                            taskTitle,
                            descriptionState.value.text,
                            selectedCategoryId,
                        )
                    }
                }
                val subtaskSectionActions =
                    subtaskHostActions?.let { host ->
                        TaskSubtaskSectionActions(
                            onAddSubtask = {
                                flushParentAutosave()
                                host.onOpenNewSubtask(
                                    taskTitle,
                                    descriptionState.value.text,
                                    selectedCategoryId,
                                )
                            },
                            onOpenSubtask = { sub ->
                                flushParentAutosave()
                                host.onOpenSubtask(
                                    sub,
                                    taskTitle,
                                    descriptionState.value.text,
                                    selectedCategoryId,
                                )
                            },
                            onToggleSubtask = host.onToggleSubtaskCompletion,
                            onReorderSubtasks = host.onReorderSubtasks,
                            onOpenDraftSubtask = { tempId ->
                                host.onOpenDraftSubtask(
                                    tempId,
                                    taskTitle,
                                    descriptionState.value.text,
                                    selectedCategoryId,
                                )
                            },
                            onToggleDraftSubtask = host.onToggleDraftSubtaskCompletion,
                            onReorderDraftSubtasks = host.onReorderDraftSubtasks,
                        )
                    }

                EditorSheetLayout(
                    pinFooter = !isEditingTask,
                    placement = placement,
                    footer = {
                        TaskBottomSheetFooter(
                            isEditingTask = isEditingTask,
                            taskTitle = taskTitle,
                            autoSaveEnabled = parentAutoSaveEnabled,
                            onDelete = onDelete,
                            onRequestDismiss = onRequestDismiss,
                            onConfirmClick = onFooterConfirm,
                        )
                    },
                ) {
                    TaskBottomSheetBody(
                        descriptionState = descriptionState,
                        descriptionLinkVisualTransformation = descriptionLinkVisualTransformation,
                        state =
                            TaskBottomSheetBodyState(
                                categories = categories,
                                formState = formState,
                                task = task,
                                taskTitle = taskTitle,
                                selectedCategoryId = selectedCategoryId,
                                formattedReminder = parentFormattedReminder,
                                isTitleError = isTitleError,
                                isPriorityReadOnly = task?.isCompleted == true,
                                sections = sectionsByCategory[selectedCategoryId].orEmpty(),
                                subtasks = subtasks,
                                draftSubtasks = formState.draftSubtasks,
                                attachments = formState.attachments,
                                attachmentErrors = formState.attachmentErrors,
                                priority = formState.priority,
                                titleErrorRes = formState.titleError,
                                descriptionErrorRes = formState.descriptionError,
                                isMetadataExpanded = isMetadataExpanded,
                                sessionKey = editorKey.toString(),
                                isDockedPane = isDockedPane,
                            ),
                        actions =
                            TaskBottomSheetBodyActions(
                                onTaskTitleChanged = { newValue ->
                                    val edited = resolveEditorTitleEdit(newValue, taskTitle)
                                    if (edited == null) {
                                        focusManager.clearFocus()
                                    } else {
                                        taskTitle = edited
                                        isTitleError = edited.isBlank()
                                        onClearErrors()
                                    }
                                },
                                onTaskDescriptionChanged = {
                                    updateDescription(
                                        applyTaskDescriptionDashFormatting(
                                            previousValue = descriptionState.value,
                                            proposedValue = it,
                                        ),
                                    )
                                    isDescriptionDirty = descriptionState.value.text != initialDescription
                                    onClearErrors()
                                },
                                onSelectCategory = { categoryId ->
                                    if (categoryId != selectedCategoryId) onSelectSection(null)
                                    selectedCategoryId = categoryId
                                },
                                onSetPriority = onSetPriority,
                                onClearPriority = onClearPriority,
                                onSetReminderClicked = onSetReminderClicked,
                                onClearReminder = onClearReminder,
                                onSetPeriodicity = onSetPeriodicity,
                                onClearPeriodicity = onClearPeriodicity,
                                onSetPeriodicityInterval = onSetPeriodicityInterval,
                                onSetRepeatDays = onSetRepeatDays,
                                onSetMonthDayOption = onSetMonthDayOption,
                                onToggleCompletion = onToggleCompletion,
                                onShare = onShareParentClick,
                                attachmentActions = attachmentActions,
                                onSelectSection = onSelectSection,
                                onSetPeriodicityEndDate = onSetPeriodicityEndDate,
                                subtaskSectionActions = subtaskSectionActions,
                                onMetadataExpandedChange = onMetadataExpandedChange,
                            ),
                        focusConfig =
                            TaskBottomSheetFocusConfig(
                                titleFocusRequester = parentFocusRequester,
                                focusState = parentFocusState,
                                clearEditorFocus = { focusManager.clearFocus() },
                            ),
                    )
                }
            },
            detailContent = {
                val activeSub = displaySubtaskEditor ?: return@EditorSlideContainer
                val isNewSubtask = activeSub.editingSubtask == null && activeSub.editingDraftTempId == null
                val isDraftSubtask = activeSub.editingDraftTempId != null
                val isEditingActiveSubtask = !isNewSubtask
                val activeSubtaskAutoSave = isEditingActiveSubtask && subtaskHostActions != null
                val onSubtaskConfirm: () -> Unit = {
                    isSubtaskTitleError = subtaskTitle.isBlank()
                    if (!isSubtaskTitleError) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        subtaskHostActions?.onSaveSubtask(
                            subtaskTitle,
                            subtaskDescriptionState.value.text,
                            false,
                        )
                    }
                }
                val onSubtaskDelete: (() -> Unit)? =
                    when {
                        activeSub.editingSubtask != null && subtaskHostActions != null -> {
                            { subtaskHostActions.onDeleteSubtask(activeSub.editingSubtask) }
                        }

                        activeSub.editingDraftTempId != null && subtaskHostActions != null -> {
                            { subtaskHostActions.onDeleteDraftSubtask(activeSub.editingDraftTempId) }
                        }

                        else -> {
                            null
                        }
                    }

                EditorSheetLayout(
                    pinFooter = isNewSubtask,
                    placement = placement,
                    footer = {
                        TaskBottomSheetFooter(
                            isEditingTask = isEditingActiveSubtask,
                            taskTitle = subtaskTitle,
                            autoSaveEnabled = activeSubtaskAutoSave,
                            onDelete = onSubtaskDelete,
                            onRequestDismiss = onReturnToParent,
                            onConfirmClick = onSubtaskConfirm,
                            isSubtask = true,
                        )
                    },
                ) {
                    val parentLabel =
                        taskTitle
                            .ifBlank { formState.parentTask?.title.orEmpty() }
                            .ifBlank { stringResource(R.string.subtasks_section_title) }
                    EditorSlideBackHeader(
                        parentTitle = parentLabel,
                        statusLabel =
                            when {
                                isNewSubtask -> stringResource(R.string.new_subtask_label)
                                isDraftSubtask -> stringResource(R.string.draft_subtask_in_label)
                                else -> stringResource(R.string.subtask_label)
                            },
                        backContentDescription = stringResource(R.string.back_to_parent_task, parentLabel),
                        onBackClick = onReturnToParent,
                        backButtonTestTag = TASK_SHEET_PARENT_PILL_TEST_TAG,
                    )
                    TaskBottomSheetBody(
                        descriptionState = subtaskDescriptionState,
                        descriptionLinkVisualTransformation = subtaskLinkVisualTransformation,
                        state =
                            TaskBottomSheetBodyState(
                                categories = categories,
                                formState = formState,
                                task = activeSub.editingSubtask,
                                taskTitle = subtaskTitle,
                                selectedCategoryId = selectedCategoryId,
                                formattedReminder = subtaskFormattedReminder,
                                isTitleError = isSubtaskTitleError,
                                isPriorityReadOnly = activeSub.editingSubtask?.isCompleted == true,
                                isSubtaskPane = true,
                                attachments = activeSub.attachments,
                                attachmentErrors = activeSub.attachmentErrors,
                                priority = activeSub.priority,
                                titleErrorRes = activeSub.titleError,
                                descriptionErrorRes = activeSub.descriptionError,
                            ),
                        actions =
                            TaskBottomSheetBodyActions(
                                onTaskTitleChanged = { newValue ->
                                    val edited = resolveEditorTitleEdit(newValue, subtaskTitle)
                                    if (edited == null) {
                                        focusManager.clearFocus()
                                    } else {
                                        subtaskTitle = edited
                                        isSubtaskTitleError = edited.isBlank()
                                        onClearErrors()
                                    }
                                },
                                onTaskDescriptionChanged = {
                                    updateSubtaskDescription(
                                        applyTaskDescriptionDashFormatting(
                                            previousValue = subtaskDescriptionState.value,
                                            proposedValue = it,
                                        ),
                                    )
                                    isSubtaskDescriptionDirty =
                                        subtaskDescriptionState.value.text != initialSubtaskDescription
                                    onClearErrors()
                                },
                                onSelectCategory = {},
                                onSetPriority = onSetPriority,
                                onClearPriority = onClearPriority,
                                onSetReminderClicked = onSetReminderClicked,
                                onClearReminder = onClearReminder,
                                onSetPeriodicity = {},
                                onClearPeriodicity = {},
                                onSetPeriodicityInterval = {},
                                onSetRepeatDays = {},
                                onSetMonthDayOption = {},
                                onToggleCompletion =
                                    activeSub.editingSubtask?.let { sub ->
                                        { subtaskHostActions?.onToggleSubtaskCompletion(sub) }
                                    },
                                onShare = onShareSubtaskClick,
                                attachmentActions = attachmentActions,
                            ),
                        focusConfig =
                            TaskBottomSheetFocusConfig(
                                titleFocusRequester = subtaskFocusRequester,
                                focusState = subtaskFocusState,
                                clearEditorFocus = { focusManager.clearFocus() },
                            ),
                    )
                }
            },
        )
        // Registered after EditorSlideContainer so it runs first and closes IME before peeking back.
        TaskEditorBackHandler(focusState = activeFocusState)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderPickerDialogs(
    showDatePicker: Boolean,
    showTimePicker: Boolean,
    showPermissionCheck: Boolean,
    currentReminder: LocalDateTime?,
    tempSelectedDate: LocalDate?,
    onPickDate: (LocalDate) -> Unit,
    onDismissDatePicker: () -> Unit,
    onPickTime: (LocalDate, Int, Int) -> Unit,
    onDismissTimePicker: () -> Unit,
    onGrantPermission: () -> Unit,
    onDismissPermission: () -> Unit,
) {
    if (showDatePicker) {
        val futureDatesOnly =
            remember {
                object : SelectableDates {
                    override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                        val today =
                            Clock.System
                                .now()
                                .toLocalDateTime(TimeZone.currentSystemDefault())
                                .date
                        return utcTimeMillis >= today.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
                    }
                }
            }
        TempoDatePickerDialog(
            initialDate =
                currentReminder?.date
                    ?: Clock.System
                        .now()
                        .toLocalDateTime(TimeZone.currentSystemDefault())
                        .date,
            onConfirm = onPickDate,
            onDismiss = onDismissDatePicker,
            selectableDates = futureDatesOnly,
        )
    }

    if (showTimePicker) {
        val now = remember { Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()) }
        TempoTimePickerDialog(
            initialHour = currentReminder?.hour ?: now.hour,
            initialMinute = currentReminder?.minute ?: now.minute,
            onConfirm = { hour, minute ->
                onPickTime(tempSelectedDate ?: now.date, hour, minute)
            },
            onDismiss = onDismissTimePicker,
        )
    }

    if (showPermissionCheck) {
        HandleReminderPermissions(
            show = true,
            onGrantPermissions = onGrantPermission,
            onDismiss = onDismissPermission,
        )
    }
}

@Composable
private fun rememberLinkStyling(descriptionState: DescriptionEditorState): IncrementalLinkVisualTransformation {
    val linkColor = MaterialTheme.colorScheme.primary
    return remember(descriptionState, linkColor) {
        IncrementalLinkVisualTransformation(
            initialText = descriptionState.value.text,
            linkColor = linkColor,
        )
    }
}

private fun isReturnToParentShortcut(keyEvent: androidx.compose.ui.input.key.KeyEvent): Boolean =
    keyEvent.type == KeyEventType.KeyDown &&
        keyEvent.isAltPressed &&
        keyEvent.key == Key.DirectionLeft

private fun computeSheetHasUnsavedChanges(
    isEditingTask: Boolean,
    parentAutoSaveEnabled: Boolean,
    taskTitle: String,
    hasParentUnsavedChanges: Boolean,
    subtaskEditor: TasksContract.SubtaskEditorState?,
    isEditingPersistedSubtask: Boolean,
    isEditingAnySubtask: Boolean,
    subtaskTitle: String,
    isSubtaskDescriptionDirty: Boolean,
): Boolean {
    val hasNewSubtaskInput =
        !isEditingAnySubtask && hasNewSubtaskUnsavedInput(subtaskEditor, subtaskTitle, isSubtaskDescriptionDirty)
    return when {
        !isEditingTask -> hasParentUnsavedChanges || hasNewSubtaskInput
        subtaskEditor != null && isEditingPersistedSubtask -> !canAutosaveEditorTitle(subtaskTitle)
        subtaskEditor != null -> hasNewSubtaskInput
        parentAutoSaveEnabled && canAutosaveEditorTitle(taskTitle) -> false
        else -> hasParentUnsavedChanges
    }
}

private fun hasNewSubtaskUnsavedInput(
    subtaskEditor: TasksContract.SubtaskEditorState?,
    subtaskTitle: String,
    isSubtaskDescriptionDirty: Boolean,
): Boolean =
    subtaskEditor != null &&
        (
            subtaskTitle.isNotBlank() ||
                isSubtaskDescriptionDirty ||
                subtaskEditor.priority != null ||
                subtaskEditor.reminderDate != null ||
                subtaskEditor.attachments.isNotEmpty()
        )
