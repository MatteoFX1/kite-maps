package app.kite

actual object Secrets {
    actual fun get(name: String): String? = runCatching { SecretStore.bridge?.read(name) }.getOrNull()
    actual fun set(name: String, value: String?): Boolean =
        runCatching { SecretStore.bridge?.write(name, value?.ifEmpty { null }) == true }.getOrDefault(false)
}
