package cn.zhangheng.shuqi.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat

/**
 * 通讯录选号。
 *
 * 注意：系统联系人选择器返回的只是「这个联系人」的 uri，回到 App 之后要把它里面的号码读出来。
 * 读号码有两条路：
 *  1. 有 READ_CONTACTS 权限时，按 CONTACT_ID 查 Phone 表，SIM 卡、多账户、合并联系人都能查到；
 *  2. 没有权限（或某些系统把权限过滤了）时，退到所选 uri 下面的 entities 子表，
 *     这条路径通常随选择器一起被临时授权，能读出这一个联系人的号码。
 * 两条都不行才算「没存号码」，别把「没给权限」误报成「没号码」。
 */
object Contacts {

    /** 有没有通讯录读取权限；调用方在打开选择器前先请求，能省掉后面一堆空结果 */
    fun canRead(ctx: Context): Boolean = ContextCompat.checkSelfPermission(
        ctx, Manifest.permission.READ_CONTACTS
    ) == PackageManager.PERMISSION_GRANTED

    /** 联系人显示名，用来在客户姓名空着时顺手填上。 */
    fun displayName(ctx: Context, uri: Uri): String {
        // 路线一：直接问所选的这个 uri
        val direct = runCatching {
            ctx.contentResolver.query(
                uri, arrayOf(ContactsContract.Contacts.DISPLAY_NAME), null, null, null
            )?.use { c -> if (c.moveToFirst()) c.getString(0) ?: "" else "" } ?: ""
        }.getOrDefault("")
        if (direct.isNotBlank()) return direct

        // 路线二：没 READ_CONTACTS 权限时 uri 上往往读不到名字，
        // 退到 entities 子表，跟读号码一样借选择器带过来的临时授权
        return runCatching {
            val entity = Uri.withAppendedPath(
                uri, ContactsContract.Contacts.Entity.CONTENT_DIRECTORY
            )
            ctx.contentResolver.query(
                entity,
                arrayOf(ContactsContract.Contacts.Entity.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { c -> if (c.moveToFirst()) c.getString(0) ?: "" else "" } ?: ""
        }.getOrDefault("")
    }

    /** 从系统通讯录返回的联系人 uri 里把号码读出来，带上是手机还是座机。 */
    fun numbersOf(ctx: Context, uri: Uri): List<Pair<String, String>> {
        val out = LinkedHashMap<String, String>()

        // 路线一：有权限就按联系人 id 查 Phone 表
        if (canRead(ctx)) {
            val id = contactId(ctx, uri)
            if (id > 0L) {
                runCatching {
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
                            val number = clean(c.getString(0))
                            if (number.isNotEmpty()) out.putIfAbsent(number, typeLabel(c.getInt(1)))
                        }
                    }
                }
            }
        }

        // 路线二：顺着所选 uri 读 entities，借选择器的临时授权
        if (out.isEmpty()) {
            runCatching {
                val entity = Uri.withAppendedPath(
                    uri, ContactsContract.Contacts.Entity.CONTENT_DIRECTORY
                )
                ctx.contentResolver.query(
                    entity,
                    arrayOf(
                        ContactsContract.Contacts.Entity.MIMETYPE,
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.TYPE
                    ),
                    null,
                    null,
                    null
                )?.use { c ->
                    val phoneMime = ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
                    while (c.moveToNext()) {
                        if (c.getString(0) != phoneMime) continue
                        val number = clean(c.getString(1))
                        if (number.isNotEmpty()) out.putIfAbsent(number, typeLabel(c.getInt(2)))
                    }
                }
            }
        }

        return out.map { it.key to it.value }
    }

    private fun contactId(ctx: Context, uri: Uri): Long = try {
        ctx.contentResolver.query(
            uri, arrayOf(ContactsContract.Contacts._ID), null, null, null
        )?.use { c -> if (c.moveToFirst()) c.getLong(0) else -1L } ?: -1L
    } catch (e: Exception) {
        -1L
    }

    /**
     * 号码清洗：只留数字和开头的 +，全角数字转半角。
     * 有些联系人存的是「138 0013 8000」「+86-138-0013-8000」「１３８…」，
     * 甚至只有空格或加号，必须清完再判断空，否则会往输入框塞一个空字符串。
     */
    private fun clean(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        val sb = StringBuilder()
        for (ch in raw) {
            when {
                ch in '0'..'9' -> sb.append(ch)
                ch in '０'..'９' -> sb.append('0' + (ch - '０'))
                ch == '+' && sb.isEmpty() -> sb.append(ch)
            }
        }
        val digits = sb.count { it in '0'..'9' }
        return if (digits >= 5) sb.toString() else ""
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
