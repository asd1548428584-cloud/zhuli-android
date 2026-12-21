package com.zhuli.assistant.platform.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 联系人只读（V1.4 §11.5：只读姓名 + 号码，最小字段，上限 500）。
 *
 * 不写入、不自动上传；READ_CONTACTS 未授权时返回空。
 */
data class ContactRecord(
    val displayName: String?,
    val number: String?,
)

class ContactsReader(private val context: Context) {

    suspend fun readAll(limit: Int = DEFAULT_LIMIT): List<ContactRecord> =
        withContext(Dispatchers.IO) {
            runCatching { readAllBlocking(limit) }.getOrDefault(emptyList())
        }

    private fun readAllBlocking(limit: Int): List<ContactRecord> {
        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CONTACTS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return emptyList()
        }

        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
        )
        val records = mutableListOf<ContactRecord>()
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            null,
            null,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC",
        )?.use { cursor ->
            val idxName = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val idxNumber = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext() && records.size < limit) {
                records += ContactRecord(
                    displayName = cursor.getStringSafe(idxName),
                    number = cursor.getStringSafe(idxNumber),
                )
            }
        }
        return records
    }

    companion object {
        /** 默认上限 500（规格要求）。 */
        const val DEFAULT_LIMIT = 500
    }
}
