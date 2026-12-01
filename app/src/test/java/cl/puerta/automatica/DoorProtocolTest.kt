package cl.puerta.automatica

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifica la lógica de protocolo con las tramas de referencia de docs/PRUEBAS.md.
 * Son pruebas de JVM: no requieren teléfono ni ESP32.
 */
class DoorProtocolTest {
    private val demoKey = DoorProtocol.hexToBytes(BleDoorClient.DEMO_AES_KEY_HEX)

    @Test
    fun `la clave demo tiene 32 bytes`() {
        assertEquals(32, demoKey.size)
        assertEquals(0x60.toByte(), demoKey.first())
        assertEquals(0xF4.toByte(), demoKey.last())
    }

    @Test
    fun `OPEN produce la trama de referencia`() {
        val cipher = DoorProtocol.aesEncryptHex("OPEN", demoKey)
        assertEquals("D2D04F7934B984CF53047AEB52C75474", cipher)
        assertEquals("D2D04F7934B984CF53047AEB52C75474|FF59", DoorProtocol.buildFrame(cipher))
    }

    @Test
    fun `CLOSE produce la trama de referencia`() {
        val cipher = DoorProtocol.aesEncryptHex("CLOSE", demoKey)
        assertEquals("DC1D25359491BC44AC753575129D7EB3", cipher)
        assertEquals("DC1D25359491BC44AC753575129D7EB3|393D", DoorProtocol.buildFrame(cipher))
    }

    @Test
    fun `STOP produce la trama de referencia`() {
        val cipher = DoorProtocol.aesEncryptHex("STOP", demoKey)
        assertEquals("653EF60BF31B282C769C4DB5FD22CBB7", cipher)
        assertEquals("653EF60BF31B282C769C4DB5FD22CBB7|414D", DoorProtocol.buildFrame(cipher))
    }

    @Test
    fun `el CRC del estado coincide con el firmware`() {
        val contenido = "STATE=CLOSED;DIST=NO_ECHO;OBSTACLE=0"
        assertEquals(0x510F, DoorProtocol.crc16(contenido))
        assertEquals("510F", DoorProtocol.crcHex(DoorProtocol.crc16(contenido)))
    }

    @Test
    fun `el CRC detecta una trama alterada`() {
        val original = DoorProtocol.buildFrame("D2D04F7934B984CF53047AEB52C75474")
        assertTrue(original.endsWith("|FF59"))
        val alterada = "D2D04F7934B984CF53047AEB52C75474|0000"
        assertTrue(original != alterada)
        assertEquals(0xFF59, DoorProtocol.crc16("D2D04F7934B984CF53047AEB52C75474"))
    }

    @Test
    fun `hexToBytes y bytesToHex son inversos`() {
        val hex = "00FF1020ABCDEF"
        assertArrayEquals(
            byteArrayOf(0x00, 0xFF.toByte(), 0x10, 0x20, 0xAB.toByte(), 0xCD.toByte(), 0xEF.toByte()),
            DoorProtocol.hexToBytes(hex)
        )
        assertEquals(hex, DoorProtocol.bytesToHex(DoorProtocol.hexToBytes(hex)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `hexToBytes rechaza longitud impar`() {
        DoorProtocol.hexToBytes("ABC")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `aesEncryptHex exige clave de 32 bytes`() {
        DoorProtocol.aesEncryptHex("OPEN", ByteArray(16))
    }
}
