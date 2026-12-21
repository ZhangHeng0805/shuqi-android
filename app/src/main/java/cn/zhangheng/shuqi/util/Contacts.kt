package cn.zhangheng.shuqi.util

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract

object Contacts {

    /** 联系人显示名，用来在客户姓名空着时顺手填上。 */
    fun displayName(ctx: Context, uri: Uri): String = try {
        ctx.contentResolver.query(
            uri, arrayOf(ContactsContract.Contacts.DISPLAY_NAME), null, null, null
        )?.use { c -> if (c.moveToFirst()) c.getString(0) ?: "" else "" } ?: ""
    } catch (e: Exception) {
        ""
    }

    /** 从系统通讯录返回的联系人 uri 里把号码读出来，带上是手机还是座机。 */
    fun numbersOf(ctx: Context, uri: Uri): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        try {
            val id = ctx.contentResolver.query(
                uri, arrayOf(ContactsContract.Contacts._ID), null, null, null
            )?.use { c -> if (c.moveToFirst()) c.getLong(0) else -1L } ?: -1L
            if (id <= 0L) return out

            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.TYPE
                ),
                "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID}=?",
                arrayOf(id.toString()),
                null
            )?.use { c ->
                while (c.moveToNext()) {
                    val number = c.getString(0)?.replace(" ", "")?.replace("-", "") ?: continue
                    if (number.isBlank()) continue
                    if (out.any { it.first == number }) continue
                    out += number to typeLabel(c.getInt(1))
                }
            }
        } catch (e: Exception) {
            // 读不到就当没号码，让用户自己手打
        }
        return out
    }

    private fun typeLabel(type: Int): String = when (type) {
        ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE -> "手机"
        ContactsContract.CommonDataKinds.Phone.TYPE_HOME -> "住宅"
        ContactsContract.CommonDataKinds.Phone.TYPE_WORK -> "单位"
        ContactsContract.CommonDataKinds.Phone.TYPE_FAX_HOME,
        ContactsContract.CommonDataKinds.Phone.TYPE_FAX_WORK -> "传真"
        else -> "其他"
    }
}
