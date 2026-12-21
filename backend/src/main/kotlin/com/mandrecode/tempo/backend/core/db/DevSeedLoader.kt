package com.mandrecode.tempo.backend.core.db

import org.slf4j.LoggerFactory
import java.sql.SQLException
import javax.sql.DataSource

/**
 * Loads idempotent local-development fixture data from `db/seed/dev_seed.sql`.
 *
 * Strictly gated to [DatabaseEnvironment.DEVELOPMENT]: calling [seedForDevelopment] in any
 * non-development environment throws [IllegalStateException] before touching the database.
 */
class DevSeedLoader(
    private val resourcePath: String = DEFAULT_SEED_RESOURCE_PATH,
) {
    private val logger = LoggerFactory.getLogger(DevSeedLoader::class.java)

    /**
     * Applies development seed fixtures when [environment] is [DatabaseEnvironment.DEVELOPMENT].
     *
     * @throws IllegalStateException if invoked in any non-development environment.
     */
    fun seedForDevelopment(
        environment: DatabaseEnvironment,
        dataSource: DataSource,
    ) {
        check(environment.isDevelopment) {
            "Refusing to apply development seed fixtures in environment $environment"
        }

        val sql = loadSeedSql()
        dataSource.connection.use { connection ->
            val previousAutoCommit = connection.autoCommit
            connection.autoCommit = false
            try {
                connection.createStatement().use { statement ->
                    statement.execute(sql)
                }
                connection.commit()
                logger.info("Applied development seed fixtures from {}", resourcePath)
            } catch (ex: SQLException) {
                try {
                    connection.rollback()
                } catch (rollbackEx: SQLException) {
                    ex.addSuppressed(rollbackEx)
                }
                throw ex
            } finally {
                connection.autoCommit = previousAutoCommit
            }
        }
    }

    /**
     * Startup convenience helper that seeds ONLY when [environment] is
     * [DatabaseEnvironment.DEVELOPMENT] and [enabled] is `true`. Returns `true` if seeding ran.
     */
    fun seedOnStartupIfDevelopment(
        environment: DatabaseEnvironment,
        enabled: Boolean,
        dataSource: DataSource,
    ): Boolean {
        if (!environment.isDevelopment || !enabled) {
            logger.info(
                "Skipping development seed fixtures (environment={}, enabled={})",
                environment,
                enabled,
            )
            return false
        }
        seedForDevelopment(environment = environment, dataSource = dataSource)
        return true
    }

    internal fun loadSeedSql(): String {
        val stream =
            requireNotNull(DevSeedLoader::class.java.classLoader.getResourceAsStream(resourcePath)) {
                "Development seed SQL resource not found on classpath: $resourcePath"
            }
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    companion object {
        const val DEFAULT_SEED_RESOURCE_PATH: String = "db/seed/dev_seed.sql"
    }
}
