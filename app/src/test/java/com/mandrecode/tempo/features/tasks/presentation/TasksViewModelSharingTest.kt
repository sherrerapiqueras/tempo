package com.mandrecode.tempo.features.tasks.presentation

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.data.preferences.TasksScreenPreferencesRepository
import com.mandrecode.tempo.features.sharing.domain.model.CategoryRole
import com.mandrecode.tempo.features.sharing.domain.usecase.ObserveCategoryRolesUseCase
import com.mandrecode.tempo.features.tasks.domain.model.Category
import com.mandrecode.tempo.features.tasks.domain.model.CategoryDeletionSnapshot
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.model.TaskDeletionSnapshot
import com.mandrecode.tempo.features.tasks.domain.model.TaskSection
import com.mandrecode.tempo.features.tasks.domain.repository.CategoryRepository
import com.mandrecode.tempo.features.tasks.domain.repository.TaskAttachmentRepository
import com.mandrecode.tempo.features.tasks.domain.repository.TaskRepository
import com.mandrecode.tempo.features.tasks.domain.usecase.DeleteCategoryUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.DeleteCompletedTasksUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.DeleteTaskUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.SetDefaultCategoryUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.TaskSectionUseCases
import com.mandrecode.tempo.features.tasks.presentation.model.SortOption
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.time.Clock

@OptIn(ExperimentalCoroutinesApi::class)
class TasksViewModelSharingTest {
    private val testDispatcher = StandardTestDispatcher()
    private val taskRepository = mockk<TaskRepository>(relaxed = true)
    private val categoryRepository = mockk<CategoryRepository>(relaxed = true)
    private val deleteCategoryUseCase = mockk<DeleteCategoryUseCase>(relaxed = true)
    private val deleteTaskUseCase = mockk<DeleteTaskUseCase>(relaxed = true)
    private val deleteCompletedTasksUseCase = mockk<DeleteCompletedTasksUseCase>(relaxed = true)
    private val setDefaultCategoryUseCase = mockk<SetDefaultCategoryUseCase>(relaxed = true)
    private val preferences = mockk<TasksScreenPreferencesRepository>(relaxed = true)
    private val attachments = mockk<TaskAttachmentRepository>(relaxed = true)
    private val sectionUseCases = mockk<TaskSectionUseCases>(relaxed = true)
    private val observeCategoryRolesUseCase = mockk<ObserveCategoryRolesUseCase>(relaxed = true)

    private val tasks = MutableStateFlow<List<Task>>(emptyList())
    private val categories = MutableStateFlow<List<Category>>(emptyList())
    private val roles = MutableStateFlow<Map<String, CategoryRole>>(emptyMap())

    private val inbox = Category(id = 1L, name = "Inbox", isDefault = true, uid = "inbox-uid")
    private val sharedCategory = Category(id = 2L, name = "Groceries", uid = "shared-uid")
    private val sharedTask = Task(id = 10L, title = "Eggs", description = "", categoryId = 2L)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        categories.value = listOf(inbox, sharedCategory)
        tasks.value = listOf(sharedTask)
        every { taskRepository.getAllTasks() } returns tasks
        every { categoryRepository.getAllCategories() } returns categories
        every { sectionUseCases.repository.getAllSections() } returns flowOf(emptyList())
        every { attachments.observeAttachments(any()) } returns flowOf(emptyList())
        every { observeCategoryRolesUseCase() } returns roles
        every { preferences.getSelectedCategoryId() } returns sharedCategory.id
        every { preferences.getSortOption(any()) } returns SortOption.MANUAL
        every { preferences.getShowCompletedTasks() } returns true
        every { preferences.getCollapsedSectionIds() } returns emptySet()
        every { preferences.isTaskSheetMetadataExpanded() } returns true
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel() =
        TasksViewModel(
            taskRepository = taskRepository,
            categoryRepository = categoryRepository,
            createTaskUseCase = mockk(relaxed = true),
            updateTaskUseCase = mockk(relaxed = true),
            deleteTaskUseCase = deleteTaskUseCase,
            toggleTaskCompletionUseCase = mockk(relaxed = true),
            createCategoryUseCase = mockk(relaxed = true),
            updateCategoryUseCase = mockk(relaxed = true),
            deleteCategoryUseCase = deleteCategoryUseCase,
            setDefaultCategoryUseCase = setDefaultCategoryUseCase,
            reorderCategoriesUseCase = mockk(relaxed = true),
            deleteCompletedTasksUseCase = deleteCompletedTasksUseCase,
            clearAllRemindersUseCase = mockk(relaxed = true),
            reorderTasksUseCase = mockk(relaxed = true),
            permissionChecker = mockk(relaxed = true),
            tasksScreenPreferencesRepository = preferences,
            defaultDispatcher = testDispatcher,
            restoreDeletedTasksUseCase = mockk(relaxed = true),
            restoreDeletedCategoryUseCase = mockk(relaxed = true),
            taskAttachmentRepository = attachments,
            sectionUseCases = sectionUseCases,
            clock = Clock.System,
            createTaskWithSubtasksUseCase = mockk(relaxed = true),
            observeCategoryRolesUseCase = observeCategoryRolesUseCase,
        )

    @Test
    fun `owner deleting shared category emits snackbar without undo action`() =
        runTest {
            roles.value = mapOf(sharedCategory.uid to CategoryRole.OWNER)
            coEvery { deleteCategoryUseCase(sharedCategory) } returns
                DeleteCategoryUseCase.Result.Success(
                    snapshot =
                        CategoryDeletionSnapshot(
                            category = sharedCategory,
                            tasks = emptyList(),
                        ),
                    isShared = true,
                )
            val viewModel = createViewModel()
            val effects = mutableListOf<TasksContract.UiEffect>()
            val collector =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.uiEffect.collect { effects.add(it) }
                }
            advanceUntilIdle()

            viewModel.deleteCategory(sharedCategory)
            advanceUntilIdle()

            val snackbar = effects.filterIsInstance<TasksContract.UiEffect.ShowSnackbar>().single()
            assertThat(snackbar.actionResId).isNull()
            assertThat(snackbar.deletionToken).isNull()
            assertThat(snackbar.boldSegment).isNotNull()
            collector.cancel()
        }

    @Test
    fun `remote deletion of open task closes sheet and shows snackbar`() =
        runTest {
            val viewModel = createViewModel()
            val effects = mutableListOf<TasksContract.UiEffect>()
            val collector =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.uiEffect.collect { effects.add(it) }
                }
            advanceUntilIdle()

            viewModel.onEvent(TasksContract.UiEvent.ShowTaskDialog(sharedTask))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.taskForm.isVisible).isTrue()

            tasks.value = emptyList()
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.taskForm.isVisible).isFalse()
            assertThat(effects.filterIsInstance<TasksContract.UiEffect.ShowSnackbar>().map { it.messageResId })
                .contains(R.string.msg_task_removed_remotely)
            collector.cancel()
        }

    @Test
    fun `remote deletion of open category closes sheet and shows snackbar`() =
        runTest {
            val viewModel = createViewModel()
            val effects = mutableListOf<TasksContract.UiEffect>()
            val collector =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.uiEffect.collect { effects.add(it) }
                }
            advanceUntilIdle()

            viewModel.showCategoryDialog(sharedCategory)
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.categoryForm.isVisible).isTrue()

            categories.value = listOf(inbox)
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.categoryForm.isVisible).isFalse()
            assertThat(effects.filterIsInstance<TasksContract.UiEffect.ShowSnackbar>().map { it.messageResId })
                .contains(R.string.msg_category_removed_remotely)
            collector.cancel()
        }

    @Test
    fun `viewer cannot open delete completed tasks confirmation dialog`() =
        runTest {
            roles.value = mapOf(sharedCategory.uid to CategoryRole.VIEWER)
            val viewModel = createViewModel()
            val effects = mutableListOf<TasksContract.UiEffect>()
            val collector =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.uiEffect.collect { effects.add(it) }
                }
            advanceUntilIdle()

            viewModel.requestDeleteCompletedTasks()
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.showDeleteCompletedConfirmationDialog).isFalse()
            assertThat(effects.filterIsInstance<TasksContract.UiEffect.ShowSnackbar>().map { it.messageResId })
                .contains(R.string.msg_viewer_read_only)
            collector.cancel()
        }

    @Test
    fun `setDefaultCategory for viewer shows read-only snackbar without flipping editing flag`() =
        runTest {
            coEvery { setDefaultCategoryUseCase(sharedCategory.id) } returns false
            val viewModel = createViewModel()
            val effects = mutableListOf<TasksContract.UiEffect>()
            val collector =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.uiEffect.collect { effects.add(it) }
                }
            advanceUntilIdle()
            viewModel.showCategoryDialog(sharedCategory.copy(isDefault = false))
            advanceUntilIdle()

            viewModel.setDefaultCategory(sharedCategory.id)
            advanceUntilIdle()

            assertThat(
                viewModel.uiState.value.categoryForm.editingCategory
                    ?.isDefault,
            ).isFalse()
            assertThat(effects.filterIsInstance<TasksContract.UiEffect.ShowSnackbar>().map { it.messageResId })
                .contains(R.string.msg_viewer_read_only)
            collector.cancel()
        }

    @Test
    fun `deleteTask empty snapshot for non-viewer does not show viewer snackbar`() =
        runTest {
            coEvery { deleteTaskUseCase(sharedTask) } returns
                TaskDeletionSnapshot.TaskTree(rootTaskId = sharedTask.id, tasks = emptyList())
            val viewModel = createViewModel()
            val effects = mutableListOf<TasksContract.UiEffect>()
            val collector =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.uiEffect.collect { effects.add(it) }
                }
            advanceUntilIdle()

            viewModel.deleteTask(sharedTask)
            advanceUntilIdle()

            assertThat(effects).isEmpty()
            collector.cancel()
        }

    @Test
    fun `confirmDeleteCompletedTasks empty snapshot skips undo snackbar`() =
        runTest {
            coEvery { deleteCompletedTasksUseCase(sharedCategory.id) } returns
                TaskDeletionSnapshot.CompletedTasks(categoryId = sharedCategory.id, tasks = emptyList())
            val viewModel = createViewModel()
            val effects = mutableListOf<TasksContract.UiEffect>()
            val collector =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.uiEffect.collect { effects.add(it) }
                }
            advanceUntilIdle()

            viewModel.confirmDeleteCompletedTasks()
            advanceUntilIdle()

            assertThat(effects).isEmpty()
            collector.cancel()
        }

    @Test
    fun `deleteSection returning null for viewer shows read-only snackbar`() =
        runTest {
            roles.value = mapOf(sharedCategory.uid to CategoryRole.VIEWER)
            coEvery { sectionUseCases.delete(5L) } returns null
            val viewModel = createViewModel()
            val effects = mutableListOf<TasksContract.UiEffect>()
            val collector =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.uiEffect.collect { effects.add(it) }
                }
            advanceUntilIdle()

            viewModel.deleteSection(TaskSection(id = 5L, categoryId = sharedCategory.id, name = "A", rank = "a0"))
            advanceUntilIdle()

            assertThat(effects.filterIsInstance<TasksContract.UiEffect.ShowSnackbar>().map { it.messageResId })
                .contains(R.string.msg_viewer_read_only)
            collector.cancel()
        }
}
