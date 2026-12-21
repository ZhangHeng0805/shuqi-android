package cn.zhangheng.shuqi.data

import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 备份文件的加解密。
 *
 * 导出的备份默认可以是密文：AES-GCM，口令经 PBKDF2 派生密钥（盐每次随机），
 * 文件头带 "SHUQI-ENC-1:" 前缀，导入时凭前缀认出是密文并要求输口令。
 * GCM 自带完整性校验，改一个字节都解不开。
 */
object BackupCrypto {

    private const val MAGIC = "SHUQI-ENC-1:"
    private const val ITER = 60000
    private const val TAG_BITS = 128
    private const val SALT = 16
    private const val IV = 12

    fun isEncrypted(text: String): Boolean = text.trimStart().startsWith(MAGIC)

    fun encrypt(plain: String, pass: String): String {
        val salt = ByteArray(SALT).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, derive(pass, salt), GCMParameterSpec(TAG_BITS, iv))
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val all = ByteArray(salt.size + iv.size + ct.size)
        salt.copyInto(all, 0)
        iv.copyInto(all, salt.size)
        ct.copyInto(all, salt.size + iv.size)
        return MAGIC + Base64.encodeToString(all, Base64.NO_WRAP)
    }

    /** 口令不对 / 文件坏了都返回 null */
    fun decrypt(text: String, pass: String): String? = try {
        val body = text.trimStart().removePrefix(MAGIC).filterNot { it == '\n' || it == '\r' || it == ' ' }
        val all = Base64.decode(body, Base64.NO_WRAP)
        if (all.size < SALT + IV + 16) null else {
            val salt = all.copyOfRange(0, SALT)
            val iv = all.copyOfRange(SALT, SALT + IV)
            val ct = all.copyOfRange(SALT + IV, all.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, derive(pass, salt), GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }
    } catch (e: Exception) {
        null
    }

    private fun derive(pass: String, salt: ByteArray): SecretKeySpec {
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(pass.toCharArray(), salt, ITER, 256)
        return SecretKeySpec(f.generateSecret(spec).encoded, "AES")
    }

    fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
            .joinToString("") { b -> "%02x".format(b) }

    /** 同步用的 6 位配对码，两台手机对一下就知道是不是同一份数据 */
    fun pairCode(key: String): String {
        val h = sha256(key)
        val a = h.take(3).toInt(16) % 1000
        val b = h.substring(3, 6).toInt(16) % 1000
        return "%03d %03d".format(a, b)
    }

    /** 同步会话的短密钥，写进二维码，不走 Wi-Fi 明文 */
    fun sessionKey(): String {
        val chars = "abcdefghijkmnpqrstuvwxyz23456789"
        return (1..12).map { chars.random() }.joinToString("")
    }
}
