package com.mandrecode.tempo.features.tasks.presentation

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.preferences.TasksScreenPreferencesRepository
import com.mandrecode.tempo.core.domain.model.Priority
import com.mandrecode.tempo.core.domain.model.ScheduleResult
import com.mandrecode.tempo.features.tasks.domain.model.AttachmentImportResult
import com.mandrecode.tempo.features.tasks.domain.model.Category
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.model.TaskAttachment
import com.mandrecode.tempo.features.tasks.domain.model.TaskDeletionSnapshot
import com.mandrecode.tempo.features.tasks.domain.repository.CategoryRepository
import com.mandrecode.tempo.features.tasks.domain.repository.TaskAttachmentRepository
import com.mandrecode.tempo.features.tasks.domain.repository.TaskRepository
import com.mandrecode.tempo.features.tasks.domain.usecase.CreateTaskUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.CreateTaskWithSubtasksUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.DeleteTaskUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.TaskSectionUseCases
import com.mandrecode.tempo.features.tasks.domain.usecase.UpdateTaskUseCase
import com.mandrecode.tempo.features.tasks.presentation.model.SortOption
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class TasksViewModelSubtasksSheetTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var taskRepository: TaskRepository
    private lateinit var categoryRepository: CategoryRepository
    private lateinit var createTaskUseCase: CreateTaskUseCase
    private lateinit var updateTaskUseCase: UpdateTaskUseCase
    private lateinit var deleteTaskUseCase: DeleteTaskUseCase
    private lateinit var taskAttachmentRepository: TaskAttachmentRepository
    private lateinit var createTaskWithSubtasksUseCase: CreateTaskWithSubtasksUseCase
    private lateinit var viewModel: TasksViewModel

    private val workCategory = Category(id = 2L, name = "Work", isDefault = true)
    private val parentTask = Task(id = 10L, title = "Launch", description = "Main", categoryId = 2L)
    private val subtask = Task(id = 11L, title = "Slides", description = "Deck", categoryId = 2L, parentTaskId = 10L)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        taskRepository = mockk(relaxed = true)
        categoryRepository = mockk(relaxed = true)
        createTaskUseCase = mockk(relaxed = true)
        updateTaskUseCase = mockk(relaxed = true)
        deleteTaskUseCase = mockk(relaxed = true)
        taskAttachmentRepository = mockk(relaxed = true)
        createTaskWithSubtasksUseCase = mockk(relaxed = true)

        coEvery { taskRepository.getAllTasks() } returns flowOf(listOf(parentTask, subtask))
        coEvery { taskRepository.getTaskById(10L) } returns parentTask
        coEvery { taskRepository.getTaskById(11L) } returns subtask
        coEvery { categoryRepository.getAllCategories() } returns flowOf(listOf(workCategory))
        every { taskAttachmentRepository.observeAttachments(any()) } returns flowOf(emptyList())

        val prefs = mockk<TasksScreenPreferencesRepository>(relaxed = true)
        every { prefs.getSelectedCategoryId() } returns 2L
        every { prefs.getSortOption(any()) } returns SortOption.MANUAL
        every { prefs.getShowCompletedTasks() } returns true
        every { prefs.getCollapsedSectionIds() } returns emptySet()
        every { prefs.isTaskSheetMetadataExpanded() } returns true

        val sectionUseCases =
            mockk<TaskSectionUseCases>(relaxed = true) {
                every { repository.getAllSections() } returns flowOf(emptyList())
            }
        val clock =
            object : Clock {
                override fun now(): Instant = Instant.parse("2026-12-28T10:00:00Z")
            }

        viewModel =
            TasksViewModel(
                taskRepository = taskRepository,
                categoryRepository = categoryRepository,
                createTaskUseCase = createTaskUseCase,
                updateTaskUseCase = updateTaskUseCase,
                deleteTaskUseCase = deleteTaskUseCase,
                toggleTaskCompletionUseCase = mockk(relaxed = true),
                createCategoryUseCase = mockk(relaxed = true),
                updateCategoryUseCase = mockk(relaxed = true),
                deleteCategoryUseCase = mockk(relaxed = true),
                setDefaultCategoryUseCase = mockk(relaxed = true),
                reorderCategoriesUseCase = mockk(relaxed = true),
                deleteCompletedTasksUseCase = mockk(relaxed = true),
                clearAllRemindersUseCase = mockk(relaxed = true),
                reorderTasksUseCase = mockk(relaxed = true),
                permissionChecker = mockk(relaxed = true),
                tasksScreenPreferencesRepository = prefs,
                defaultDispatcher = testDispatcher,
                restoreDeletedTasksUseCase = mockk(relaxed = true),
                restoreDeletedCategoryUseCase = mockk(relaxed = true),
                taskAttachmentRepository = taskAttachmentRepository,
                sectionUseCases = sectionUseCases,
                clock = clock,
                createTaskWithSubtasksUseCase = createTaskWithSubtasksUseCase,
                observeCategoryRolesUseCase =
                    mockk(relaxed = true) { every { this@mockk() } returns flowOf(emptyMap()) },
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `opening a subtask directly loads parent and sets enteredFromParent false`() =
        runTest {
            viewModel.onEvent(TasksContract.UiEvent.ShowTaskDialog(task = subtask))
            advanceUntilIdle()

            val form = viewModel.uiState.value.taskForm
            assertThat(form.isVisible).isTrue()
            assertThat(form.editingTask).isEqualTo(parentTask)
            assertThat(form.subtaskEditor?.editingSubtask).isEqualTo(subtask)
            assertThat(form.subtaskEditor?.enteredFromParent).isFalse()
        }

    @Test
    fun `opening a subtask from parent sets enteredFromParent true`() =
        runTest {
            viewModel.onEvent(TasksContract.UiEvent.ShowTaskDialog(task = parentTask))
            advanceUntilIdle()

            viewModel.onEvent(
                TasksContract.UiEvent.OpenSubtaskEditor(
                    subtask = subtask,
                    parentTitle = "Launch updated",
                    parentDescription = "Main",
                    parentCategoryId = 2L,
                ),
            )
            advanceUntilIdle()

            val form = viewModel.uiState.value.taskForm
            assertThat(form.subtaskEditor?.enteredFromParent).isTrue()
            assertThat(form.subtaskEditor?.editingSubtask).isEqualTo(subtask)
            assertThat(form.draftTitle).isEqualTo("Launch updated")
        }

    @Test
    fun `updating a subtask never unlinks parentTaskId or changes categoryId`() =
        runTest {
            coEvery { updateTaskUseCase(any()) } returns UpdateTaskUseCase.Result.Success(ScheduleResult.Skipped)
            viewModel.onEvent(TasksContract.UiEvent.ShowTaskDialog(task = subtask))
            advanceUntilIdle()

            viewModel.onEvent(
                TasksContract.UiEvent.CreateOrUpdateTask(
                    title = "Renamed",
                    description = "Updated",
                    categoryId = 999L,
                ),
            )
            advanceUntilIdle()

            // When subtaskEditor is active, SaveSubtask preserves parent; also verify ShowTaskDialog(parentTask) path:
            viewModel.onEvent(TasksContract.UiEvent.ReturnToParentTask)
            viewModel.onEvent(
                TasksContract.UiEvent.SaveSubtask(
                    title = "Renamed",
                    description = "Updated",
                    autoSave = false,
                ),
            )
            advanceUntilIdle()

            // Verify direct SaveSubtask keeps parentTaskId and categoryId intact.
            viewModel.onEvent(
                TasksContract.UiEvent.OpenSubtaskEditor(subtask, "Launch", "Main", 2L),
            )
            viewModel.onEvent(
                TasksContract.UiEvent.SaveSubtask(title = "Renamed", description = "Updated", autoSave = false),
            )
            advanceUntilIdle()

            coVerify {
                updateTaskUseCase(
                    match { it.id == 11L && it.parentTaskId == 10L && it.categoryId == 2L && it.title == "Renamed" },
                )
            }
        }

    @Test
    fun `draft subtasks can be created, toggled, reordered, saved with parent atomically`() =
        runTest {
            coEvery { createTaskWithSubtasksUseCase(any(), any(), any()) } returns
                CreateTaskWithSubtasksUseCase.Result.Success(
                    parentTaskId = 50L,
                    scheduleResult = ScheduleResult.Skipped,
                )

            viewModel.onEvent(TasksContract.UiEvent.ShowTaskDialog())
            advanceUntilIdle()

            // Add first draft subtask
            viewModel.onEvent(TasksContract.UiEvent.OpenNewSubtaskEditor("New parent", "Desc", 2L))
            viewModel.onEvent(TasksContract.UiEvent.SetPriority(Priority.HIGH))
            viewModel.onEvent(TasksContract.UiEvent.SaveSubtask("Step A", "Notes A", autoSave = false))
            advanceUntilIdle()

            // Add second draft subtask
            viewModel.onEvent(TasksContract.UiEvent.OpenNewSubtaskEditor("New parent", "Desc", 2L))
            viewModel.onEvent(TasksContract.UiEvent.SaveSubtask("Step B", "", autoSave = false))
            advanceUntilIdle()

            val drafts = viewModel.uiState.value.taskForm.draftSubtasks
            assertThat(drafts.map { it.title }).containsExactly("Step A", "Step B").inOrder()
            assertThat(drafts.first().priority).isEqualTo(Priority.HIGH)

            // Toggle and reorder
            viewModel.onEvent(TasksContract.UiEvent.ToggleDraftSubtaskCompletion(drafts[0].tempId))
            viewModel.onEvent(TasksContract.UiEvent.ReorderDraftSubtasks(0, 1))
            advanceUntilIdle()

            val reordered = viewModel.uiState.value.taskForm.draftSubtasks
            assertThat(reordered.map { it.title }).containsExactly("Step B", "Step A").inOrder()
            assertThat(reordered[1].isCompleted).isTrue()

            // Confirm parent save
            viewModel.onEvent(TasksContract.UiEvent.CreateOrUpdateTask("New parent", "Desc", 2L))
            advanceUntilIdle()

            coVerify {
                createTaskWithSubtasksUseCase(
                    match { it.title == "New parent" && it.categoryId == 2L },
                    any(),
                    match { list -> list.map { it.title } == listOf("Step B", "Step A") && list[1].isCompleted },
                )
            }
        }

    @Test
    fun `cancelling a new parent discards draft subtask pending attachments`() =
        runTest {
            val draftAttachment =
                TaskAttachment(
                    displayName = "doc.pdf",
                    mimeType = "application/pdf",
                    sizeBytes = 42L,
                    storedName = "draft_doc.pdf",
                )
            coEvery { taskAttachmentRepository.importFile("content://doc") } returns
                AttachmentImportResult.Imported(draftAttachment)

            viewModel.onEvent(TasksContract.UiEvent.ShowTaskDialog())
            advanceUntilIdle()
            viewModel.onEvent(TasksContract.UiEvent.OpenNewSubtaskEditor("Parent", "", 2L))
            viewModel.onEvent(TasksContract.UiEvent.AddAttachments(listOf("content://doc")))
            advanceUntilIdle()
            viewModel.onEvent(TasksContract.UiEvent.SaveSubtask("Draft step", "", autoSave = false))
            advanceUntilIdle()

            viewModel.onEvent(TasksContract.UiEvent.HideTaskDialog)
            advanceUntilIdle()

            coVerify { taskAttachmentRepository.discard(draftAttachment) }
            assertThat(viewModel.uiState.value.taskForm.isVisible).isFalse()
        }

    @Test
    fun `deleting subtask entered from parent slides back without closing sheet`() =
        runTest {
            coEvery { deleteTaskUseCase(subtask) } returns
                TaskDeletionSnapshot.TaskTree(rootTaskId = 11L, tasks = listOf(subtask))

            viewModel.onEvent(TasksContract.UiEvent.ShowTaskDialog(task = parentTask))
            advanceUntilIdle()
            viewModel.onEvent(TasksContract.UiEvent.OpenSubtaskEditor(subtask, "Launch", "Main", 2L))
            viewModel.onEvent(TasksContract.UiEvent.ConfirmDeleteTask(subtask))
            advanceUntilIdle()

            val form = viewModel.uiState.value.taskForm
            assertThat(form.isVisible).isTrue()
            assertThat(form.editingTask).isEqualTo(parentTask)
            assertThat(form.subtaskEditor).isNull()
        }

    @Test
    fun `deleting directly opened subtask closes the sheet`() =
        runTest {
            coEvery { deleteTaskUseCase(subtask) } returns
                TaskDeletionSnapshot.TaskTree(rootTaskId = 11L, tasks = listOf(subtask))

            viewModel.onEvent(TasksContract.UiEvent.ShowTaskDialog(task = subtask))
            advanceUntilIdle()
            viewModel.onEvent(TasksContract.UiEvent.ConfirmDeleteTask(subtask))
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.taskForm.isVisible).isFalse()
        }

    @Test
    fun `creating new subtask for persisted parent saves, attaches, and returns to parent`() =
        runTest {
            val attachment =
                TaskAttachment(
                    displayName = "note.txt",
                    mimeType = "text/plain",
                    sizeBytes = 10L,
                    storedName = "note.txt",
                )
            coEvery { taskAttachmentRepository.importFile("content://note") } returns
                AttachmentImportResult.Imported(attachment)
            coEvery { createTaskUseCase(any()) } returns
                CreateTaskUseCase.Result.Success(taskId = 77L, scheduleResult = ScheduleResult.Skipped)

            viewModel.onEvent(TasksContract.UiEvent.ShowTaskDialog(task = parentTask))
            advanceUntilIdle()
            viewModel.onEvent(TasksContract.UiEvent.OpenNewSubtaskEditor("Launch", "Main", 2L))
            viewModel.onEvent(TasksContract.UiEvent.SetReminder(2027, 2, 1, 9, 0))
            viewModel.onEvent(TasksContract.UiEvent.AddAttachments(listOf("content://note")))
            advanceUntilIdle()
            viewModel.onEvent(TasksContract.UiEvent.SaveSubtask("Follow up", "Details", autoSave = false))
            advanceUntilIdle()

            coVerify { taskAttachmentRepository.attach(listOf(attachment), 77L) }
            assertThat(viewModel.uiState.value.taskForm.subtaskEditor).isNull()
            assertThat(viewModel.uiState.value.expandedTaskIds).contains(10L)
        }

    @Test
    fun `draft subtask edit, delete, reminder clear, and priority clear work in memory`() =
        runTest {
            val draftAttachment =
                TaskAttachment(
                    displayName = "a.pdf",
                    mimeType = "application/pdf",
                    sizeBytes = 50L,
                    storedName = "a.pdf",
                )
            coEvery { taskAttachmentRepository.importFile("content://a") } returns
                AttachmentImportResult.Imported(draftAttachment)

            viewModel.onEvent(TasksContract.UiEvent.ShowTaskDialog())
            advanceUntilIdle()
            viewModel.onEvent(TasksContract.UiEvent.OpenNewSubtaskEditor("Parent", "", 2L))
            viewModel.onEvent(TasksContract.UiEvent.SetPriority(Priority.LOW))
            viewModel.onEvent(TasksContract.UiEvent.ClearPriority)
            viewModel.onEvent(TasksContract.UiEvent.SetReminder(2027, 2, 2, 8, 30))
            viewModel.onEvent(TasksContract.UiEvent.ClearReminder)
            viewModel.onEvent(TasksContract.UiEvent.AddAttachments(listOf("content://a")))
            advanceUntilIdle()
            viewModel.onEvent(TasksContract.UiEvent.SaveSubtask("Temp", "D", autoSave = false))
            advanceUntilIdle()

            val draftId =
                viewModel.uiState.value.taskForm.draftSubtasks
                    .single()
                    .tempId
            viewModel.onEvent(TasksContract.UiEvent.OpenDraftSubtaskEditor(draftId, "Parent", "", 2L))
            viewModel.onEvent(TasksContract.UiEvent.SaveSubtask("Temp edited", "D2", autoSave = true))
            assertThat(
                viewModel.uiState.value.taskForm.subtaskEditor
                    ?.title,
            ).isEqualTo("Temp edited")
            viewModel.onEvent(TasksContract.UiEvent.DeleteDraftSubtask(draftId))
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.taskForm.draftSubtasks).isEmpty()
            assertThat(viewModel.uiState.value.taskForm.subtaskEditor).isNull()
            coVerify { taskAttachmentRepository.discard(draftAttachment) }
        }

    @Test
    fun `returning from unsaved new subtask discards its pending attachments`() =
        runTest {
            val unsaved =
                TaskAttachment(
                    displayName = "tmp.png",
                    mimeType = "image/png",
                    sizeBytes = 20L,
                    storedName = "tmp.png",
                )
            coEvery { taskAttachmentRepository.importFile("content://tmp") } returns
                AttachmentImportResult.Imported(unsaved)

            viewModel.onEvent(TasksContract.UiEvent.ShowTaskDialog(task = parentTask))
            advanceUntilIdle()
            viewModel.onEvent(TasksContract.UiEvent.OpenNewSubtaskEditor("Launch", "Main", 2L))
            viewModel.onEvent(TasksContract.UiEvent.AddAttachments(listOf("content://tmp")))
            advanceUntilIdle()
            viewModel.onEvent(TasksContract.UiEvent.ReturnToParentTask)
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.taskForm.subtaskEditor).isNull()
            coVerify { taskAttachmentRepository.discard(unsaved) }
        }

    @Test
    fun `subtask validation errors and schedule outcomes update state cleanly`() =
        runTest {
            viewModel.onEvent(TasksContract.UiEvent.ShowTaskDialog(task = parentTask))
            advanceUntilIdle()
            viewModel.onEvent(TasksContract.UiEvent.OpenNewSubtaskEditor("Launch", "Main", 2L))
            viewModel.onEvent(TasksContract.UiEvent.SaveSubtask("   ", "", autoSave = false))
            assertThat(
                viewModel.uiState.value.taskForm.subtaskEditor
                    ?.titleError,
            ).isNotNull()

            viewModel.onEvent(TasksContract.UiEvent.ClearTaskErrors)
            assertThat(
                viewModel.uiState.value.taskForm.subtaskEditor
                    ?.titleError,
            ).isNull()

            coEvery { updateTaskUseCase(any()) } returns
                UpdateTaskUseCase.Result.Success(ScheduleResult.Failure("err"))
            viewModel.onEvent(TasksContract.UiEvent.OpenSubtaskEditor(subtask, "Launch", "Main", 2L))
            viewModel.onEvent(TasksContract.UiEvent.SaveSubtask("Slides", "Deck", autoSave = true))
            advanceUntilIdle()
            assertThat(
                viewModel.uiState.value.taskForm.subtaskEditor
                    ?.editingSubtask
                    ?.title,
            ).isEqualTo("Slides")
        }

    @Test
    fun `remove attachment and open failure route to subtask pane when active`() =
        runTest {
            val unsaved =
                TaskAttachment(
                    displayName = "rm.pdf",
                    mimeType = "application/pdf",
                    sizeBytes = 15L,
                    storedName = "rm.pdf",
                )
            coEvery { taskAttachmentRepository.importFile("content://rm") } returns
                AttachmentImportResult.Imported(unsaved)

            viewModel.onEvent(TasksContract.UiEvent.ShowTaskDialog())
            advanceUntilIdle()
            viewModel.onEvent(TasksContract.UiEvent.OpenNewSubtaskEditor("Parent", "", 2L))
            viewModel.onEvent(TasksContract.UiEvent.AddAttachments(listOf("content://rm")))
            advanceUntilIdle()
            viewModel.onEvent(TasksContract.UiEvent.AttachmentOpenFailed)
            advanceUntilIdle()
            assertThat(
                viewModel.uiState.value.taskForm.subtaskEditor
                    ?.attachmentErrors,
            ).hasSize(1)

            viewModel.onEvent(TasksContract.UiEvent.RemoveAttachment(unsaved))
            advanceUntilIdle()
            assertThat(
                viewModel.uiState.value.taskForm.subtaskEditor
                    ?.attachments,
            ).isEmpty()
            coVerify { taskAttachmentRepository.discard(unsaved) }
        }

    @Test
    fun `saving new parent with pending attachments does not discard them`() =
        runTest {
            val parentAttachment =
                TaskAttachment(
                    displayName = "parent.pdf",
                    mimeType = "application/pdf",
                    sizeBytes = 100L,
                    storedName = "parent.pdf",
                )
            val draftAttachment =
                TaskAttachment(
                    displayName = "child.pdf",
                    mimeType = "application/pdf",
                    sizeBytes = 50L,
                    storedName = "child.pdf",
                )
            coEvery { taskAttachmentRepository.importFile("content://parent") } returns
                AttachmentImportResult.Imported(parentAttachment)
            coEvery { taskAttachmentRepository.importFile("content://child") } returns
                AttachmentImportResult.Imported(draftAttachment)
            coEvery { createTaskWithSubtasksUseCase(any(), any(), any()) } returns
                CreateTaskWithSubtasksUseCase.Result.Success(
                    parentTaskId = 99L,
                    scheduleResult = ScheduleResult.Skipped,
                )

            viewModel.onEvent(TasksContract.UiEvent.ShowTaskDialog())
            advanceUntilIdle()
            viewModel.onEvent(TasksContract.UiEvent.AddAttachments(listOf("content://parent")))
            advanceUntilIdle()
            viewModel.onEvent(TasksContract.UiEvent.OpenNewSubtaskEditor("Parent", "", 2L))
            viewModel.onEvent(TasksContract.UiEvent.AddAttachments(listOf("content://child")))
            advanceUntilIdle()
            viewModel.onEvent(TasksContract.UiEvent.SaveSubtask("Draft", "", autoSave = false))
            advanceUntilIdle()

            viewModel.onEvent(TasksContract.UiEvent.CreateOrUpdateTask("Parent", "", 2L))
            advanceUntilIdle()

            coVerify(exactly = 0) { taskAttachmentRepository.discard(any()) }
            coVerify {
                createTaskWithSubtasksUseCase(
                    any(),
                    listOf(parentAttachment),
                    match { it.single().pendingAttachments == listOf(draftAttachment) },
                )
            }
        }

    @Test
    fun `dismissing sheet on unsaved new subtask of persisted parent discards its pending attachments`() =
        runTest {
            val tempAttachment =
                TaskAttachment(
                    displayName = "orphan.pdf",
                    mimeType = "application/pdf",
                    sizeBytes = 33L,
                    storedName = "orphan.pdf",
                )
            coEvery { taskAttachmentRepository.importFile("content://orphan") } returns
                AttachmentImportResult.Imported(tempAttachment)

            viewModel.onEvent(TasksContract.UiEvent.ShowTaskDialog(task = parentTask))
            advanceUntilIdle()
            viewModel.onEvent(TasksContract.UiEvent.OpenNewSubtaskEditor("Launch", "Main", 2L))
            viewModel.onEvent(TasksContract.UiEvent.AddAttachments(listOf("content://orphan")))
            advanceUntilIdle()

            viewModel.onEvent(TasksContract.UiEvent.HideTaskDialog)
            advanceUntilIdle()

            coVerify { taskAttachmentRepository.discard(tempAttachment) }
        }

    @Test
    fun `adding and removing attachments on existing draft subtask syncs draftSubtasks list`() =
        runTest {
            val extraAttachment =
                TaskAttachment(
                    displayName = "extra.png",
                    mimeType = "image/png",
                    sizeBytes = 25L,
                    storedName = "extra.png",
                )
            coEvery { taskAttachmentRepository.importFile("content://extra") } returns
                AttachmentImportResult.Imported(extraAttachment)

            viewModel.onEvent(TasksContract.UiEvent.ShowTaskDialog())
            advanceUntilIdle()
            viewModel.onEvent(TasksContract.UiEvent.OpenNewSubtaskEditor("Parent", "", 2L))
            viewModel.onEvent(TasksContract.UiEvent.SaveSubtask("Draft A", "", autoSave = false))
            advanceUntilIdle()

            val draftId =
                viewModel.uiState.value.taskForm.draftSubtasks
                    .single()
                    .tempId
            viewModel.onEvent(TasksContract.UiEvent.OpenDraftSubtaskEditor(draftId, "Parent", "", 2L))
            viewModel.onEvent(TasksContract.UiEvent.AddAttachments(listOf("content://extra")))
            advanceUntilIdle()

            assertThat(
                viewModel.uiState.value.taskForm.draftSubtasks
                    .single()
                    .attachments,
            ).containsExactly(extraAttachment)

            viewModel.onEvent(TasksContract.UiEvent.RemoveAttachment(extraAttachment))
            advanceUntilIdle()

            assertThat(
                viewModel.uiState.value.taskForm.draftSubtasks
                    .single()
                    .attachments,
            ).isEmpty()
            coVerify { taskAttachmentRepository.discard(extraAttachment) }
        }

    @Test
    fun `creating new subtask after changing persisted parent category uses updated draftCategoryId`() =
        runTest {
            coEvery { createTaskUseCase(any()) } returns
                CreateTaskUseCase.Result.Success(taskId = 88L, scheduleResult = ScheduleResult.Skipped)

            viewModel.onEvent(TasksContract.UiEvent.ShowTaskDialog(task = parentTask))
            advanceUntilIdle()
            viewModel.onEvent(TasksContract.UiEvent.OpenNewSubtaskEditor("Launch", "Main", 7L))
            viewModel.onEvent(TasksContract.UiEvent.SaveSubtask("Step in new cat", "", autoSave = false))
            advanceUntilIdle()

            coVerify {
                createTaskUseCase(
                    match { it.title == "Step in new cat" && it.parentTaskId == 10L && it.categoryId == 7L },
                )
            }
        }

    @Test
    fun `direct subtask entry sets parentTaskId null while keeping parentTask reference`() =
        runTest {
            viewModel.onEvent(TasksContract.UiEvent.ShowTaskDialog(task = subtask))
            advanceUntilIdle()

            val form = viewModel.uiState.value.taskForm
            assertThat(form.parentTaskId).isNull()
            assertThat(form.editingTask).isEqualTo(parentTask)
            assertThat(form.parentTask).isEqualTo(parentTask)
            assertThat(form.subtaskEditor?.editingSubtask).isEqualTo(subtask)
        }
}
