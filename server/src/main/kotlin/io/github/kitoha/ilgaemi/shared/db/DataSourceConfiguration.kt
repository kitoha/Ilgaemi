package io.github.kitoha.ilgaemi.shared.db

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.github.kitoha.ilgaemi.shared.config.IlgaemiProperties
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.simple.JdbcClient
import org.sqlite.SQLiteConfig
import org.sqlite.SQLiteDataSource
import java.nio.file.Path
import javax.sql.DataSource

@Configuration(proxyBeanMethods = false)
class DataSourceConfiguration {

    @Bean(destroyMethod = "close")
    @Primary
    fun writerDataSource(properties: IlgaemiProperties): HikariDataSource {
        val sqliteConfig = commonSqliteConfig().apply {
            setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE)
            setJournalMode(SQLiteConfig.JournalMode.WAL)
        }
        return HikariDataSource(
            HikariConfig().apply {
                poolName = "sqlite-writer"
                dataSource = sqliteDataSource(properties.db, sqliteConfig)
                maximumPoolSize = WRITER_POOL_SIZE
                minimumIdle = WRITER_POOL_SIZE
                connectionTimeout = WRITER_CONNECTION_TIMEOUT_MILLIS
                leakDetectionThreshold = WRITER_LEAK_DETECTION_MILLIS
            },
        )
    }

    @Bean(destroyMethod = "close")
    fun readerDataSource(properties: IlgaemiProperties): HikariDataSource {
        val sqliteConfig = commonSqliteConfig().apply {
            setReadOnly(true)
        }
        return HikariDataSource(
            HikariConfig().apply {
                poolName = "sqlite-reader"
                dataSource = sqliteDataSource(properties.db, sqliteConfig)
                maximumPoolSize = READER_POOL_SIZE
                isReadOnly = true
            },
        )
    }

    @Bean
    @Primary
    fun writerJdbcClient(writerDataSource: DataSource): JdbcClient = JdbcClient.create(writerDataSource)

    @Bean
    fun readerJdbcClient(@Qualifier("readerDataSource") readerDataSource: DataSource): JdbcClient =
        JdbcClient.create(readerDataSource)

    private fun commonSqliteConfig(): SQLiteConfig = SQLiteConfig().apply {
        setBusyTimeout(BUSY_TIMEOUT_MILLIS)
        setSynchronous(SQLiteConfig.SynchronousMode.NORMAL)
        enforceForeignKeys(true)
    }

    private fun sqliteDataSource(db: Path, sqliteConfig: SQLiteConfig): SQLiteDataSource =
        SQLiteDataSource(sqliteConfig).apply { url = "jdbc:sqlite:$db" }

    private companion object {
        const val WRITER_POOL_SIZE = 1
        const val READER_POOL_SIZE = 4
        const val BUSY_TIMEOUT_MILLIS = 5_000
        const val WRITER_CONNECTION_TIMEOUT_MILLIS = 2_000L
        const val WRITER_LEAK_DETECTION_MILLIS = 10_000L
    }
}
