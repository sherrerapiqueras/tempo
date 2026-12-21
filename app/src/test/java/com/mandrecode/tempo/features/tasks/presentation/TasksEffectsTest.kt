package com.mandrecode.tempo.features.tasks.presentation

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.R
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test

class TasksEffectsTest {
    @Test
    fun givenSubjectAndText_whenBuildShareTaskIntent_thenConfiguresPlainTextActionSendIntent() {
        var requestedAction: String? = null
        val intent = mockk<Intent>(relaxed = true)

        val result =
            buildShareTaskIntent(
                subject = "Buy groceries",
                text = "Buy groceries\n\n- [ ] Milk",
                intentFactory = { action ->
                    requestedAction = action
                    intent
                },
            )

        assertThat(result).isSameInstanceAs(intent)
        assertThat(requestedAction).isEqualTo(Intent.ACTION_SEND)
        verify { intent.type = "text/plain" }
        verify { intent.putExtra(Intent.EXTRA_SUBJECT, "Buy groceries") }
        verify { intent.putExtra(Intent.EXTRA_TEXT, "Buy groceries\n\n- [ ] Milk") }
    }

    @Test
    fun givenShareableContext_whenShareTaskText_thenLaunchesChooserAndReturnsTrue() {
        val context = mockk<Context>(relaxed = true)
        val sendIntent = mockk<Intent>(relaxed = true)
        val chooserIntent = mockk<Intent>(relaxed = true)
        every { context.getString(R.string.share_task) } returns "Share task"

        var capturedSendIntent: Intent? = null
        var capturedTitle: CharSequence? = null

        val launched =
            context.shareTaskText(
                subject = "Buy groceries",
                text = "Buy groceries\n\nOrganic only",
                intentFactory = { sendIntent },
                chooserFactory = { target, title ->
                    capturedSendIntent = target
                    capturedTitle = title
                    chooserIntent
                },
            )

        assertThat(launched).isTrue()
        assertThat(capturedSendIntent).isSameInstanceAs(sendIntent)
        assertThat(capturedTitle).isEqualTo("Share task")
        verify { context.startActivity(chooserIntent) }
    }

    @Test
    fun givenNoShareHandler_whenShareTaskText_thenCatchesActivityNotFoundAndReturnsFalse() {
        val context = mockk<Context>(relaxed = true)
        val sendIntent = mockk<Intent>(relaxed = true)
        val chooserIntent = mockk<Intent>(relaxed = true)
        every { context.getString(R.string.share_task) } returns "Share task"
        every { context.startActivity(chooserIntent) } throws ActivityNotFoundException("no share target")

        val launched =
            context.shareTaskText(
                subject = "Buy groceries",
                text = "Buy groceries",
                intentFactory = { sendIntent },
                chooserFactory = { _, _ -> chooserIntent },
            )

        assertThat(launched).isFalse()
    }
}
