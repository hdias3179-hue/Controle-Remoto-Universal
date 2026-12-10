package com.example.data.local

import com.example.data.security.SecureTokenCipher
import com.example.model.ProtocolCapabilities
import com.example.model.TvBrand
import com.example.model.TvDevice
import com.example.model.TvProtocolType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class TvRepository(private val dao: TvDeviceDao) {

    val savedTvsFlow: Flow<List<TvDevice>> = dao.observeAll().map { entities ->
        entities.map { it.toDomain() }
    }

    suspend fun saveTv(device: TvDevice, plainCredential: String? = null) {
        val existing = dao.getById(device.id)
        val encrypted = when {
            !plainCredential.isNullOrEmpty() -> SecureTokenCipher.encrypt(plainCredential)
            existing != null -> existing.encryptedCredential
            else -> ""
        }
        val entity = TvDeviceEntity(
            id = device.id,
            name = device.name,
            brandName = device.brand.name,
            modelName = device.modelName,
            ipAddress = device.ipAddress,
            macAddress = device.macAddress,
            port = device.port,
            protocolName = device.protocolType.name,
            isPrimary = existing?.isPrimary ?: device.isPrimary,
            encryptedCredential = encrypted,
            lastConnectedAt = device.lastConnectedAt,
        )
        dao.upsert(entity)
    }

    suspend fun getDecryptedCredential(tvId: String): String {
        val entity = dao.getById(tvId) ?: return ""
        return SecureTokenCipher.decrypt(entity.encryptedCredential)
    }

    suspend fun saveCredential(tvId: String, plainCredential: String) {
        val encrypted = SecureTokenCipher.encrypt(plainCredential)
        dao.updateCredential(tvId, encrypted, System.currentTimeMillis())
    }

    suspend fun updateLastConnected(tvId: String) {
        dao.updateLastConnected(tvId, System.currentTimeMillis())
    }

    suspend fun renameTv(tvId: String, newName: String) {
        dao.rename(tvId, newName.trim())
    }

    suspend fun setPrimaryTv(tvId: String) {
        dao.setPrimary(tvId)
    }

    suspend fun deleteTv(tvId: String) {
        dao.deleteById(tvId)
    }

    private fun TvDeviceEntity.toDomain(): TvDevice {
        val brand = TvBrand.entries.firstOrNull { it.name == brandName } ?: TvBrand.ANDROID_TV
        val protocol = TvProtocolType.entries.firstOrNull { it.name == protocolName } ?: brand.defaultProtocol
        return TvDevice(
            id = id,
            name = name,
            brand = brand,
            modelName = modelName,
            ipAddress = ipAddress,
            macAddress = macAddress,
            port = port,
            protocolType = protocol,
            isPrimary = isPrimary,
            hasSavedCredential = encryptedCredential.isNotEmpty(),
            lastConnectedAt = lastConnectedAt,
            capabilities = defaultCapabilitiesFor(protocol),
        )
    }

    companion object {
        fun defaultCapabilitiesFor(protocol: TvProtocolType): ProtocolCapabilities {
            return when (protocol) {
                TvProtocolType.SAMSUNG_WS -> ProtocolCapabilities(
                    supportsPowerOff = true,
                    supportsWakeOnLan = true,
                    supportsVolume = true,
                    supportsChannel = true,
                    supportsDpad = true,
                    supportsPlayback = true,
                    supportsTouchpad = true,
                    supportsKeyboard = true,
                    supportsAppLaunch = true,
                    supportsDynamicAppList = false,
                    supportsInputSource = true,
                    requiresPairingPin = false,
                )
                TvProtocolType.LG_WEBOS -> ProtocolCapabilities(
                    supportsPowerOff = true,
                    supportsWakeOnLan = true,
                    supportsVolume = true,
                    supportsChannel = true,
                    supportsDpad = true,
                    supportsPlayback = true,
                    supportsTouchpad = true,
                    supportsKeyboard = true,
                    supportsAppLaunch = true,
                    supportsDynamicAppList = true,
                    supportsInputSource = true,
                    requiresPairingPin = false,
                )
                TvProtocolType.ROKU_ECP -> ProtocolCapabilities(
                    supportsPowerOff = true,
                    supportsWakeOnLan = true,
                    supportsVolume = true,
                    supportsChannel = true,
                    supportsDpad = true,
                    supportsPlayback = true,
                    supportsTouchpad = false,
                    supportsKeyboard = true,
                    supportsAppLaunch = true,
                    supportsDynamicAppList = true,
                    supportsInputSource = true,
                    requiresPairingPin = false,
                )
                TvProtocolType.ANDROID_TV_V2 -> ProtocolCapabilities(
                    supportsPowerOff = true,
                    supportsWakeOnLan = true,
                    supportsVolume = true,
                    supportsChannel = true,
                    supportsDpad = true,
                    supportsPlayback = true,
                    supportsTouchpad = true,
                    supportsKeyboard = true,
                    supportsAppLaunch = true,
                    supportsDynamicAppList = false,
                    supportsInputSource = true,
                    requiresPairingPin = true,
                )
                TvProtocolType.SONY_BRAVIA -> ProtocolCapabilities(
                    supportsPowerOff = true,
                    supportsWakeOnLan = true,
                    supportsVolume = true,
                    supportsChannel = true,
                    supportsDpad = true,
                    supportsPlayback = true,
                    supportsTouchpad = false,
                    supportsKeyboard = false,
                    supportsAppLaunch = true,
                    supportsDynamicAppList = true,
                    supportsInputSource = true,
                    requiresPreSharedKey = true,
                )
                TvProtocolType.PHILIPS_JOINTSPACE -> ProtocolCapabilities(
                    supportsPowerOff = true,
                    supportsWakeOnLan = true,
                    supportsVolume = true,
                    supportsChannel = true,
                    supportsDpad = true,
                    supportsPlayback = true,
                    supportsTouchpad = false,
                    supportsKeyboard = true,
                    supportsAppLaunch = true,
                    supportsDynamicAppList = true,
                    supportsInputSource = true,
                )
                TvProtocolType.HISENSE_VIDAA -> ProtocolCapabilities(
                    supportsPowerOff = true,
                    supportsWakeOnLan = true,
                    supportsVolume = true,
                    supportsChannel = true,
                    supportsDpad = true,
                    supportsPlayback = true,
                    supportsTouchpad = false,
                    supportsKeyboard = false,
                    supportsAppLaunch = false,
                    supportsInputSource = true,
                    requiresPairingPin = true,
                )
                TvProtocolType.INFRARED -> ProtocolCapabilities(
                    supportsPowerOff = true,
                    supportsWakeOnLan = false,
                    supportsVolume = true,
                    supportsChannel = true,
                    supportsDpad = true,
                    supportsPlayback = true,
                    supportsTouchpad = false,
                    supportsKeyboard = false,
                    supportsAppLaunch = false,
                    supportsInputSource = true,
                )
                TvProtocolType.UNSUPPORTED -> ProtocolCapabilities(
                    supportsPowerOff = false,
                    supportsVolume = false,
                    supportsChannel = false,
                    supportsDpad = false,
                    supportsPlayback = false,
                    supportsInputSource = false,
                )
            }
        }
    }
}
