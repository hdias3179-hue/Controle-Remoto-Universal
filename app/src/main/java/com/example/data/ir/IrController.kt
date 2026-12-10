package com.example.data.ir

import android.content.Context
import android.hardware.ConsumerIrManager
import com.example.model.RemoteCommand
import com.example.model.TvBrand

sealed class IrTransmitResult {
    data object Success : IrTransmitResult()
    data class NoHardware(val message: String) : IrTransmitResult()
    data class UnsupportedCommand(val message: String) : IrTransmitResult()
}

data class IrHardwareInfo(
    val hasEmitter: Boolean,
    val frequencyRangesSummary: String,
)

/**
 * Hardware Infrared controller backed by Android's ConsumerIrManager.
 * Generates real carrier-modulated pulse/space microsecond arrays (NEC, Samsung32, Sony SIRC).
 * Never fakes IR transmission when hardware is absent.
 */
class IrController(context: Context) {

    private val irManager: ConsumerIrManager? =
        context.getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager

    fun getHardwareInfo(): IrHardwareInfo {
        val manager = irManager ?: return IrHardwareInfo(false, "ConsumerIrManager unavailable")
        val hasIr = try {
            manager.hasIrEmitter()
        } catch (_: Throwable) {
            false
        }
        if (!hasIr) {
            return IrHardwareInfo(false, "No built-in IR blaster")
        }
        val ranges = try {
            manager.carrierFrequencies?.joinToString(", ") {
                "${it.minFrequency / 1000}-${it.maxFrequency / 1000} kHz"
            } ?: "38 kHz"
        } catch (_: Throwable) {
            "38 kHz"
        }
        return IrHardwareInfo(true, ranges)
    }

    fun transmit(brand: TvBrand, command: RemoteCommand): IrTransmitResult {
        val manager = irManager
        val hasIr = try {
            manager?.hasIrEmitter() == true
        } catch (_: Throwable) {
            false
        }
        if (!hasIr || manager == null) {
            return IrTransmitResult.NoHardware(NO_IR_HARDWARE_MESSAGE_PT)
        }

        val spec = buildIrWaveform(brand, command)
            ?: return IrTransmitResult.UnsupportedCommand("No verified IR code for $brand $command")

        return try {
            manager.transmit(spec.frequencyHz, spec.patternUs)
            IrTransmitResult.Success
        } catch (t: Throwable) {
            IrTransmitResult.UnsupportedCommand(t.message ?: "IR transmit failed")
        }
    }

    data class IrWaveform(val frequencyHz: Int, val patternUs: IntArray)

    companion object {
        const val NO_IR_HARDWARE_MESSAGE_PT =
            "Seu dispositivo não possui emissor infravermelho. Utilize a conexão Wi-Fi ou um acessório IR compatível."

        fun buildIrWaveform(brand: TvBrand, command: RemoteCommand): IrWaveform? {
            return when (brand) {
                TvBrand.SAMSUNG -> samsungCodeFor(command)?.let { IrWaveform(38000, encodeSamsung32(0x0707, it)) }
                TvBrand.LG -> lgCodeFor(command)?.let { IrWaveform(38000, encodeNec(0x20DF, it)) }
                TvBrand.SONY -> sonyCodeFor(command)?.let { IrWaveform(40000, encodeSonySirc12(1, it)) }
                else -> lgCodeFor(command)?.let { IrWaveform(38000, encodeNec(0x00FF, it)) }
            }
        }

        /**
         * NEC standard 32-bit IR protocol (38 kHz):
         * Header: 9000us ON, 4500us OFF; 32 bits LSB-first; Trailing pulse: 560us ON.
         */
        fun encodeNec(address: Int, commandByte: Int): IntArray {
            val pulses = ArrayList<Int>(68)
            pulses.add(9000)
            pulses.add(4500)
            val addrLow = address and 0xFF
            val addrHigh = (address shr 8) and 0xFF
            val addrBytes = if (addrHigh != 0) intArrayOf(addrHigh, addrLow) else intArrayOf(addrLow, addrLow.inv() and 0xFF)
            val cmdInv = commandByte.inv() and 0xFF
            val allBytes = intArrayOf(addrBytes[0], addrBytes[1], commandByte and 0xFF, cmdInv)
            for (b in allBytes) {
                for (bit in 0 until 8) {
                    pulses.add(560)
                    pulses.add(if ((b and (1 shl bit)) != 0) 1690 else 560)
                }
            }
            pulses.add(560)
            return pulses.toIntArray()
        }

        /**
         * Samsung 32-bit IR protocol (38 kHz):
         * Header: 4500us ON, 4500us OFF; 32 bits LSB-first; Trailing pulse: 560us ON.
         */
        fun encodeSamsung32(customCode: Int, dataByte: Int): IntArray {
            val pulses = ArrayList<Int>(68)
            pulses.add(4500)
            pulses.add(4500)
            val c1 = (customCode shr 8) and 0xFF
            val c2 = customCode and 0xFF
            val dInv = dataByte.inv() and 0xFF
            val allBytes = intArrayOf(c1, c2, dataByte and 0xFF, dInv)
            for (b in allBytes) {
                for (bit in 0 until 8) {
                    pulses.add(560)
                    pulses.add(if ((b and (1 shl bit)) != 0) 1690 else 560)
                }
            }
            pulses.add(560)
            return pulses.toIntArray()
        }

        /**
         * Sony SIRC 12-bit IR protocol (40 kHz):
         * Header: 2400us ON, 600us OFF; 7-bit command + 5-bit device LSB-first.
         */
        fun encodeSonySirc12(deviceId: Int, commandCode: Int): IntArray {
            val pulses = ArrayList<Int>(28)
            pulses.add(2400)
            pulses.add(600)
            for (bit in 0 until 7) {
                pulses.add(if ((commandCode and (1 shl bit)) != 0) 1200 else 600)
                pulses.add(600)
            }
            for (bit in 0 until 5) {
                pulses.add(if ((deviceId and (1 shl bit)) != 0) 1200 else 600)
                pulses.add(600)
            }
            return pulses.toIntArray()
        }

        private fun samsungCodeFor(command: RemoteCommand): Int? = when (command) {
            RemoteCommand.POWER -> 0x02
            RemoteCommand.VOLUME_UP -> 0x07
            RemoteCommand.VOLUME_DOWN -> 0x0B
            RemoteCommand.MUTE -> 0x0F
            RemoteCommand.CHANNEL_UP -> 0x12
            RemoteCommand.CHANNEL_DOWN -> 0x10
            RemoteCommand.HOME -> 0x79
            RemoteCommand.BACK -> 0x58
            RemoteCommand.MENU -> 0x1A
            RemoteCommand.OK -> 0x68
            RemoteCommand.UP -> 0x60
            RemoteCommand.DOWN -> 0x61
            RemoteCommand.LEFT -> 0x65
            RemoteCommand.RIGHT -> 0x62
            RemoteCommand.PLAY -> 0x47
            RemoteCommand.PAUSE -> 0x4A
            RemoteCommand.FAST_FORWARD -> 0x48
            RemoteCommand.REWIND -> 0x45
            RemoteCommand.INPUT_SOURCE -> 0x01
            else -> null
        }

        private fun lgCodeFor(command: RemoteCommand): Int? = when (command) {
            RemoteCommand.POWER -> 0x10
            RemoteCommand.VOLUME_UP -> 0x40
            RemoteCommand.VOLUME_DOWN -> 0xC0
            RemoteCommand.MUTE -> 0x90
            RemoteCommand.CHANNEL_UP -> 0x00
            RemoteCommand.CHANNEL_DOWN -> 0x80
            RemoteCommand.HOME -> 0x3E
            RemoteCommand.BACK -> 0x14
            RemoteCommand.MENU -> 0xC2
            RemoteCommand.OK -> 0x22
            RemoteCommand.UP -> 0x02
            RemoteCommand.DOWN -> 0x82
            RemoteCommand.LEFT -> 0xE0
            RemoteCommand.RIGHT -> 0x60
            RemoteCommand.PLAY -> 0x0D
            RemoteCommand.PAUSE -> 0x5D
            RemoteCommand.FAST_FORWARD -> 0x71
            RemoteCommand.REWIND -> 0xF1
            RemoteCommand.INPUT_SOURCE -> 0xD0
            else -> null
        }

        private fun sonyCodeFor(command: RemoteCommand): Int? = when (command) {
            RemoteCommand.POWER -> 0x15
            RemoteCommand.VOLUME_UP -> 0x12
            RemoteCommand.VOLUME_DOWN -> 0x13
            RemoteCommand.MUTE -> 0x14
            RemoteCommand.CHANNEL_UP -> 0x10
            RemoteCommand.CHANNEL_DOWN -> 0x11
            RemoteCommand.HOME -> 0x60
            RemoteCommand.MENU -> 0x60
            RemoteCommand.OK -> 0x65
            RemoteCommand.UP -> 0x74
            RemoteCommand.DOWN -> 0x75
            RemoteCommand.LEFT -> 0x34
            RemoteCommand.RIGHT -> 0x33
            RemoteCommand.INPUT_SOURCE -> 0x25
            else -> null
        }
    }
}
