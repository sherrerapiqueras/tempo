package com.mandrecode.tempo.features.focus.data

import com.mandrecode.tempo.core.data.entity.SavedSessionEntity
import com.mandrecode.tempo.core.data.local.dao.SavedSessionDao
import com.mandrecode.tempo.core.di.IoDispatcher
import com.mandrecode.tempo.features.focus.data.mapper.toDomain
import com.mandrecode.tempo.features.focus.data.mapper.toEntity
import com.mandrecode.tempo.features.focus.domain.model.SavedSession
import com.mandrecode.tempo.features.focus.domain.repository.SavedSessionRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import javax.inject.Inject

class SavedSessionRepositoryImpl
    @Inject
    constructor(
        private val dao: SavedSessionDao,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) : SavedSessionRepository {
        override fun getAll(): Flow<List<SavedSession>> =
            dao
                .getAll()
                .distinctUntilChanged()
                .map { it.map(SavedSessionEntity::toDomain) }
                .distinctUntilChanged()
                .flowOn(ioDispatcher)

        override suspend fun getById(id: Long): SavedSession? = dao.getById(id)?.toDomain()

        override suspend fun remember(session: SavedSession): SavedSession =
            session.copy(id = dao.remember(session.toEntity(), keep = SavedSession.RECENT_LIMIT))
    }
