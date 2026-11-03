package com.yuanzhihong.flutter_bluetooth_plugin

import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMessageCodec
import org.mockito.Mockito
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal class FlutterBluetoothPluginTest {
    @Test
    fun onMethodCall_getPlatformVersion_returnsExpectedValue() {
        val plugin = FlutterBluetoothPlugin()

        val call = MethodCall("getPlatformVersion", null)
        val mockResult: MethodChannel.Result = Mockito.mock(MethodChannel.Result::class.java)
        plugin.onMethodCall(call, mockResult)

        Mockito.verify(mockResult).success("Android " + android.os.Build.VERSION.RELEASE)
    }

    @Test
    fun onMethodCall_unknownMethod_returnsNotImplemented() {
        val plugin = FlutterBluetoothPlugin()
        val mockResult: MethodChannel.Result = Mockito.mock(MethodChannel.Result::class.java)

        plugin.onMethodCall(MethodCall("unknownMethod", null), mockResult)

        Mockito.verify(mockResult).notImplemented()
    }

    @Test
    fun decodeBluetoothBytes_acceptsByteArrayAndReturnsDefensiveCopy() {
        val source = byteArrayOf(0, 1, 127, -128, -1)

        val decoded = decodeBluetoothBytes(source, "value")
        source[0] = 42

        assertContentEquals(byteArrayOf(0, 1, 127, -128, -1), decoded)
    }

    @Test
    fun standardMessageCodec_preservesByteArrayAsFlutterTypedData() {
        val payload = byteArrayOf(0, 1, 127, -128, -1)
        val encoded = requireNotNull(
            StandardMessageCodec.INSTANCE.encodeMessage(mapOf("value" to payload)),
        ).apply { flip() }

        val decoded = StandardMessageCodec.INSTANCE.decodeMessage(encoded) as Map<*, *>

        assertContentEquals(payload, decoded["value"] as ByteArray)
    }

    @Test
    fun decodeBluetoothBytes_rejectsNonTypedDataRepresentations() {
        val nullError = assertFailsWith<IllegalArgumentException> {
            decodeBluetoothBytes(null, "value")
        }
        val listError = assertFailsWith<IllegalArgumentException> {
            decodeBluetoothBytes(listOf(1, 2, 3), "value")
        }
        val intArrayError = assertFailsWith<IllegalArgumentException> {
            decodeBluetoothBytes(intArrayOf(1, 2, 3), "value")
        }

        assertEquals("value must be a Uint8List (Android ByteArray).", nullError.message)
        assertEquals("value must be a Uint8List (Android ByteArray).", listError.message)
        assertEquals("value must be a Uint8List (Android ByteArray).", intArrayError.message)
    }

    @Test
    fun normalizeBluetoothUuid_expandsSigAliasesAndCanonicalizesCase() {
        assertEquals(
            UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb"),
            normalizeBluetoothUuid("180D"),
        )
        assertEquals(
            UUID.fromString("12345678-0000-1000-8000-00805f9b34fb"),
            normalizeBluetoothUuid("12345678"),
        )
        assertEquals(
            UUID.fromString("12345678-1234-5678-9abc-def012345678"),
            normalizeBluetoothUuid(" 12345678-1234-5678-9ABC-DEF012345678 "),
        )
        assertEquals(
            UUID.fromString("12345678-1234-5678-9abc-def012345678"),
            normalizeBluetoothUuid("12345678123456789abcdef012345678"),
        )
    }

    @Test
    fun normalizeBluetoothUuid_rejectsMalformedValues() {
        assertFailsWith<IllegalArgumentException> { normalizeBluetoothUuid("") }
        assertFailsWith<IllegalArgumentException> { normalizeBluetoothUuid("180") }
        assertFailsWith<IllegalArgumentException> { normalizeBluetoothUuid("not-a-uuid") }
        assertFailsWith<IllegalArgumentException> {
            normalizeBluetoothUuid("1-1-1-1-1")
        }
    }

    @Test
    fun resolveRuntimePermissionStatus_distinguishesFirstUseAndPermanentDenial() {
        assertEquals("granted", resolveRuntimePermissionStatus(true, false, null))
        assertEquals("notDetermined", resolveRuntimePermissionStatus(false, false, null))
        assertEquals("denied", resolveRuntimePermissionStatus(false, true, true))
        assertEquals("denied", resolveRuntimePermissionStatus(false, true, null))
        assertEquals("permanentlyDenied", resolveRuntimePermissionStatus(false, true, false))
    }

    @Test
    fun mergeBluetoothBytes_appliesOffsetWithoutDroppingExistingBytes() {
        assertContentEquals(
            byteArrayOf(1, 9, 8, 4),
            mergeBluetoothBytes(byteArrayOf(1, 2, 3, 4), 1, byteArrayOf(9, 8)),
        )
        assertContentEquals(
            byteArrayOf(1, 2, 3, 4),
            mergeBluetoothBytes(byteArrayOf(1, 2), 2, byteArrayOf(3, 4)),
        )
    }

    @Test
    fun mergeBluetoothBytes_rejectsInvalidOffsetsAndOversizedGattValues() {
        assertFailsWith<IllegalArgumentException> {
            mergeBluetoothBytes(byteArrayOf(1, 2), 3, byteArrayOf(3))
        }
        assertFailsWith<IllegalArgumentException> {
            mergeBluetoothBytes(ByteArray(512), 512, byteArrayOf(1))
        }
    }
}
