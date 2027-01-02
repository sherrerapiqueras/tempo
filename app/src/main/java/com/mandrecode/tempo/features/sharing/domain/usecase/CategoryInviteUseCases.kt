package com.mandrecode.tempo.features.sharing.domain.usecase

import com.mandrecode.tempo.core.domain.model.DEFAULT_INBOX_UID
import com.mandrecode.tempo.features.sharing.domain.InviteLinkParser
import com.mandrecode.tempo.features.sharing.domain.model.CategoryInvite
import com.mandrecode.tempo.features.sharing.domain.model.CategoryInviteDefaults
import com.mandrecode.tempo.features.sharing.domain.model.CreatedCategoryInvite
import com.mandrecode.tempo.features.sharing.domain.model.InvitePreview
import com.mandrecode.tempo.features.sharing.domain.model.RedeemedCategoryInvite
import com.mandrecode.tempo.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.features.sharing.domain.model.SharingError
import com.mandrecode.tempo.features.sharing.domain.model.SharingResult
import com.mandrecode.tempo.features.sharing.domain.repository.CategoryInviteRepository
import jakarta.inject.Inject

class CreateCategoryInviteUseCase
    @Inject
    constructor(
        private val repository: CategoryInviteRepository,
    ) {
        suspend operator fun invoke(
            categoryUid: String,
            role: ShareableRole = CategoryInviteDefaults.DEFAULT_ROLE,
            expiresInSeconds: Int = CategoryInviteDefaults.DEFAULT_EXPIRES_IN_SECONDS,
            maxUses: Int? = CategoryInviteDefaults.DEFAULT_MAX_USES,
        ): SharingResult<CreatedCategoryInvite> {
            val validationError =
                when {
                    categoryUid == DEFAULT_INBOX_UID -> {
                        SharingError.InboxNotShareable
                    }

                    expiresInSeconds !in
                        CategoryInviteDefaults.MIN_EXPIRES_IN_SECONDS..CategoryInviteDefaults.MAX_EXPIRES_IN_SECONDS
                    -> {
                        SharingError.ValidationFailed(CODE_VALIDATION_FAILED)
                    }

                    maxUses != null &&
                        maxUses !in CategoryInviteDefaults.MIN_MAX_USES..CategoryInviteDefaults.MAX_MAX_USES
                    -> {
                        SharingError.ValidationFailed(CODE_VALIDATION_FAILED)
                    }

                    else -> {
                        null
                    }
                }
            return if (validationError != null) {
                SharingResult.Failure(validationError)
            } else {
                repository.createInvite(categoryUid, role, expiresInSeconds, maxUses)
            }
        }
    }

class ListCategoryInvitesUseCase
    @Inject
    constructor(
        private val repository: CategoryInviteRepository,
    ) {
        suspend operator fun invoke(categoryUid: String): SharingResult<List<CategoryInvite>> =
            if (categoryUid == DEFAULT_INBOX_UID) {
                SharingResult.Failure(SharingError.InboxNotShareable)
            } else {
                repository.listInvites(categoryUid)
            }
    }

class RevokeCategoryInviteUseCase
    @Inject
    constructor(
        private val repository: CategoryInviteRepository,
    ) {
        suspend operator fun invoke(
            categoryUid: String,
            inviteId: String,
        ): SharingResult<Unit> =
            if (categoryUid == DEFAULT_INBOX_UID) {
                SharingResult.Failure(SharingError.InboxNotShareable)
            } else {
                repository.revokeInvite(categoryUid, inviteId)
            }
    }

class PreviewCategoryInviteUseCase
    @Inject
    constructor(
        private val repository: CategoryInviteRepository,
    ) {
        suspend operator fun invoke(token: String): SharingResult<InvitePreview> =
            if (!isValidRequestToken(token)) {
                SharingResult.Failure(SharingError.ValidationFailed(CODE_INVALID_REQUEST))
            } else {
                repository.previewInvite(token)
            }
    }

class RedeemCategoryInviteUseCase
    @Inject
    constructor(
        private val repository: CategoryInviteRepository,
    ) {
        suspend operator fun invoke(token: String): SharingResult<RedeemedCategoryInvite> =
            if (!isValidRequestToken(token)) {
                SharingResult.Failure(SharingError.ValidationFailed(CODE_INVALID_REQUEST))
            } else {
                repository.redeemInvite(token)
            }
    }

class ParseInviteLinkUseCase
    @Inject
    constructor() {
        operator fun invoke(
            rawUri: String,
            inviteLinkHost: String,
            allowInsecureHttp: Boolean = false,
        ): String? = InviteLinkParser.parseToken(rawUri, inviteLinkHost, allowInsecureHttp)
    }

private const val CODE_VALIDATION_FAILED = "VALIDATION_FAILED"
private const val CODE_INVALID_REQUEST = "INVALID_REQUEST"

private fun isValidRequestToken(token: String): Boolean {
    val maxLength = CategoryInviteDefaults.MAX_TOKEN_LENGTH
    return token.isNotBlank() && token.length <= maxLength
}
