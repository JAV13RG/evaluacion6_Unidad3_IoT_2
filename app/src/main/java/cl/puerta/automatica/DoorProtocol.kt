package cl.puerta.automatica

import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Protocolo compartido de la demo: AES-256/ECB con padding PKCS7, CRC16-CCITT y armado
 * de la trama `<CIFRADO_HEX>|<CRC16>`.
 *
 * Se mantiene sin dependencias de Android para poder probarlo en la JVM con las tramas
 * de referencia de docs/PRUEBAS.md.
 */
object DoorProtocol {
    private const val BLOCK_SIZE = 16
    private const val HEX_DIGITS = "0123456789ABCDEF"

    fun hexToBytes(hex: String): ByteArray {
        require(hex.length % 2 == 0) { "El hexadecimal debe tener longitud par" }
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    fun bytesToHex(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val value = b.toInt() and 0xFF
            out.append(HEX_DIGITS[value ushr 4])
            out.append(HEX_DIGITS[value and 0x0F])
        }
        return out.toString()
    }

    fun pkcs7Pad(data: ByteArray): ByteArray {
        val pad = BLOCK_SIZE - (data.size % BLOCK_SIZE)
        val out = ByteArray(data.size + pad)
        data.copyInto(out)
        for (i in data.size until out.size) out[i] = pad.toByte()
        return out
    }

    /** Cifra `plain` con AES-256/ECB y devuelve el resultado en hexadecimal mayúsculas. */
    fun aesEncryptHex(plain: String, key: ByteArray): String {
        require(key.size == 32) { "Se esperaba una clave AES-256 de 32 bytes" }
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        val encrypted = cipher.doFinal(pkcs7Pad(plain.toByteArray(Charsets.UTF_8)))
        return bytesToHex(encrypted)
    }

    /** CRC16-CCITT (poly 0x1021, init 0xFFFF) sobre los bytes UTF-8 del texto. */
    fun crc16(data: String): Int {
        var crc = 0xFFFF
        for (b in data.toByteArray(Charsets.UTF_8)) {
            crc = (crc xor ((b.toInt() and 0xFF) shl 8)) and 0xFFFF
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) {
                    ((crc shl 1) xor 0x1021) and 0xFFFF
                } else {
                    (crc shl 1) and 0xFFFF
                }
            }
        }
        return crc
    }

    fun crcHex(value: Int): String = value.toString(16).uppercase().padStart(4, '0')

    fun buildFrame(payload: String): String = "$payload|${crcHex(crc16(payload))}"
}
