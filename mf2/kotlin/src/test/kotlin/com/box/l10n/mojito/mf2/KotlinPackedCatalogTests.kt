package com.box.l10n.mojito.mf2

import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors

internal object KotlinPackedCatalogTests {
    private val fixture = Path.of("../conformance/packed/catalog.mf2rb")

    fun run() {
        val catalog = Mf2PackedCatalog.open(fixture)
        val legacy = Mf2PackedCatalog.open(fixture.resolveSibling("catalog.i18n"))
        for (locale in listOf("en", "fr")) {
            val source = fixture.resolveSibling("source/$locale.json")
            val expected = KotlinJsonSupport.obj(KotlinJsonSupport.parse(source))
            for ((id, value) in expected) {
                check(catalog.source(locale, id) == value)
                check(legacy.source(locale, id) == value)
            }
        }
        val runtime = Mf2CatalogRuntime(catalog)
        check(catalog.source("en", "café") == "☕")
        check(catalog.source("en", "cafe\u0301") == null)
        check(catalog.source("fr", "共有") == "𐐷 café 😀")
        check(catalog.source("en", "empty") == "")
        check(runtime.format("en", "empty")!!.value == "")
        check(runtime.format("fr", "empty") == null)
        check(runtime.format("en-US", "plain") == null)
        check(catalog.source("EN", "plain") == null)
        check(runtime.formatToParts("en", "missing") == null)
        check(catalog.source("en", "bad") == "Hello {")
        check(runCatching { runtime.format("en", "bad") }.exceptionOrNull() is Mf2Error)
        check(runtime.format("en", "greeting", mapOf("name" to "A"))!!.value == "Hello A!")
        val parts = runtime.formatToParts("en", "same", mapOf("name" to "B"))!!
        check(parts.ok && Mf2Formatter.partsToString(parts.parts) == "Hello B!")
        val recovered = runtime.format("en", "greeting", onMissingArgument = { "?" })!!
        check(recovered.hasErrors && recovered.value == "Hello ?!")
        check(runtime.message("en", "count") === runtime.message("fr", "count"))
        check(runtime.format("en", "count", mapOf("n" to 0))!!.value == "other")
        check(runtime.format("fr", "count", mapOf("n" to 0))!!.value == "one")
        checkCaches(catalog)
        checkConcurrentFormatting(catalog)
        checkInvalidFiles()
    }

    private fun checkCaches(catalog: Mf2PackedCatalog) {
        val first = Mf2CatalogRuntime(catalog, cacheCapacity = 2)
        val second = Mf2CatalogRuntime(catalog)
        val uncached = Mf2CatalogRuntime(catalog, cacheCapacity = 0)
        val greeting = first.message("en", "greeting")!!
        val independent = second.message("en", "greeting")!!
        check(greeting == independent && greeting !== independent)
        check(uncached.message("en", "greeting") !== uncached.message("en", "greeting"))
        check(runCatching { Mf2CatalogRuntime(catalog, -1) }.exceptionOrNull() is IllegalArgumentException)
        val pattern = greeting["pattern"] as MutableList<*>
        check(runCatching { pattern.clear() }.exceptionOrNull() is UnsupportedOperationException)

        val plain = first.message("en", "plain")!!
        check(first.message("en", "same") === greeting)
        check(runCatching { first.format("en", "bad") }.exceptionOrNull() is Mf2Error)
        check(first.message("en", "empty") !== greeting)
        check(first.message("en", "greeting") === greeting)
        check(first.message("en", "plain") !== plain)
        check(second.message("en", "greeting") === independent)
    }

    private fun checkConcurrentFormatting(catalog: Mf2PackedCatalog) {
        val runtime = Mf2CatalogRuntime(catalog, cacheCapacity = 1)
        Executors.newFixedThreadPool(4).use { pool ->
            List(64) { index ->
                pool.submit {
                    val name = "guest$index"
                    val locale = if (index % 2 == 0) "en" else "fr"
                    val expected = if (locale == "en") "Hello $name!" else "Bonjour $name !"
                    check(runtime.format(locale, "greeting", mapOf("name" to name))?.value == expected)
                }
            }.forEach { it.get() }
        }
    }

    private fun checkInvalidFiles() {
        val data = Files.readAllBytes(fixture)
        val table = 12 + ByteBuffer.wrap(data).order(LITTLE_ENDIAN).getInt(8)
        reject(data.copyOf(12))
        reject(data.copyOf(table))
        reject(data.clone().apply { this[0] = 0 })
        reject(data.clone().apply { "MF2002\u0000\u0000".toByteArray().copyInto(this) })
        reject(data.clone().apply { this[7] = 1 })
        reject(data.clone().apply { "RB001\u0000\u0000x".toByteArray().copyInto(this) })
        reject(data.clone().apply { this[24] = 0xff.toByte() }) // Invalid UTF-8 in first key.
        reject(data.clone().apply { this[table] = 0 }, "en", "bad") // Zero offset with nonzero length.
        reject(data.clone().apply { this[table + 7] = 0x7f }, "en", "bad")
        reject(data.clone().apply { this[lastIndex] = 0xff.toByte() }, "fr", "共有")
    }

    private fun reject(data: ByteArray, locale: String = "en", invalidId: String? = null) {
        val file = Files.createTempFile("invalid-catalog", ".mf2rb")
        try {
            Files.write(file, data)
            val catalog = runCatching { Mf2PackedCatalog.open(file) }
            if (invalidId == null) {
                check(catalog.exceptionOrNull() is IllegalArgumentException)
            } else {
                val opened = catalog.getOrThrow()
                check(opened.source("en", "plain") == "Save")
                check(runCatching { opened.source(locale, invalidId) }.exceptionOrNull() is IllegalArgumentException)
            }
        } finally {
            Files.deleteIfExists(file)
        }
    }
}
