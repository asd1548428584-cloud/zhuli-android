package com.zhuli.assistant.core.data.db

import android.content.Context
import androidx.room.Room
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File

/** 打开加密数据库的唯一入口；A0 不允许明文回退。 */
object ZhuliDatabaseFactory {
    @Volatile
    private var sqlCipherLoaded: Boolean = false

    @Synchronized
    private fun ensureSqlCipherLoaded() {
        if (sqlCipherLoaded) return
        System.loadLibrary("sqlcipher")
        sqlCipherLoaded = true
    }

    fun create(
        context: Context,
        passphrase: ByteArray,
        name: String = ZhuliDatabase.NAME,
    ): ZhuliDatabase {
        require(passphrase.isNotEmpty()) { "EMPTY_DATABASE_PASSPHRASE" }
        ensureSqlCipherLoaded()
        return Room.databaseBuilder(context.applicationContext, ZhuliDatabase::class.java, name)
            .openHelperFactory(SupportOpenHelperFactory(passphrase))
            .addMigrations(
                ZhuliDatabase.MIGRATION_1_2,
                ZhuliDatabase.MIGRATION_2_3,
                ZhuliDatabase.MIGRATION_3_4,
                ZhuliDatabase.MIGRATION_4_5,
                ZhuliDatabase.MIGRATION_5_6,
                ZhuliDatabase.MIGRATION_6_7,
                ZhuliDatabase.MIGRATION_8_9,
                ZhuliDatabase.MIGRATION_7_8,
            )
            .build()
    }

    /**
     * SQLCipher 加密库文件头不是 "SQLite format 3\0"。如果看到明文头，说明加密没有生效，
     * 调用方必须 fail-closed（停止使用该 DB），不得继续当作安全数据库。
     */
    fun looksLikePlaintextSqlite(context: Context, name: String = ZhuliDatabase.NAME): Boolean {
        val file: File = context.getDatabasePath(name)
        if (!file.exists() || file.length() < 16L) return false
        val header = ByteArray(16)
        file.inputStream().use { input ->
            var offset = 0
            while (offset < header.size) {
                val read = input.read(header, offset, header.size - offset)
                if (read < 0) break
                offset += read
            }
        }
        return header.contentEquals(PLAINTEXT_HEADER)
    }

    private val PLAINTEXT_HEADER: ByteArray = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
}
