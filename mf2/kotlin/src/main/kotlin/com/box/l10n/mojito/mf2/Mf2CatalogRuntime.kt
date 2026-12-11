package com.box.l10n.mojito.mf2

import java.util.Collections

/** Parses and formats one catalog's messages. Set cacheCapacity to zero to disable reuse. */
class Mf2CatalogRuntime(
    private val catalog: Mf2PackedCatalog,
    private val cacheCapacity: Int = 1024,
) {
    init {
        require(cacheCapacity >= 0) { "Negative cache capacity" }
    }

    private val cache = LinkedHashMap<Long, Mf2Model>(16, 0.75f, true)
    private val defaultFunctions = Mf2FunctionRegistry.defaults()

    /** Identical source ranges can share a model across IDs and locales in this runtime. */
    fun message(locale: String, id: String): Mf2Model? {
        val cell = catalog.cell(locale, id)
        if (cell == 0L) return null
        if (cacheCapacity == 0) return parse(cell)
        synchronized(cache) {
            cache[cell]?.let { return it }
        }
        // Reading mapped pages and parsing must not block hits on other messages.
        val parsed = parse(cell)
        synchronized(cache) {
            val existing = cache.putIfAbsent(cell, parsed)
            if (cache.size > cacheCapacity) cache.pollFirstEntry()
            return existing ?: parsed
        }
    }

    private fun parse(cell: Long): Mf2Model {
        val result = Mf2Parser.parseToModel(catalog.source(cell))
        val model = result.model ?: run {
            val diagnostic = result.diagnostics.firstOrNull()
            throw Mf2Error(diagnostic?.code ?: "syntax-error", diagnostic?.message ?: "Invalid MF2 source")
        }
        return Collections.unmodifiableMap(model.mapValues { freeze(it.value) })
    }

    // Kotlin's read-only Map and List interfaces alone do not protect shared parser output.
    private fun freeze(value: Any?): Any? = when (value) {
        is Map<*, *> -> Collections.unmodifiableMap(value.mapValues { freeze(it.value) })
        is List<*> -> Collections.unmodifiableList(value.map(::freeze))
        else -> value
    }

    fun format(
        locale: String,
        id: String,
        arguments: Map<String, Any?> = emptyMap(),
        bidiIsolation: Mf2BidiIsolation = Mf2BidiIsolation.NONE,
        functions: Mf2FunctionRegistry = defaultFunctions,
        onMissingArgument: Mf2RecoveryHandler = { it.fallbackValue },
        onFormatError: Mf2RecoveryHandler = { it.fallbackValue },
    ): Mf2FormatResult? = message(locale, id)?.let {
        Mf2Formatter.formatMessage(it, arguments, locale, bidiIsolation, functions, onMissingArgument, onFormatError)
    }

    fun formatToParts(
        locale: String,
        id: String,
        arguments: Map<String, Any?> = emptyMap(),
        functions: Mf2FunctionRegistry = defaultFunctions,
        onMissingArgument: Mf2RecoveryHandler = { it.fallbackValue },
        onFormatError: Mf2RecoveryHandler = { it.fallbackValue },
    ): Mf2PartsResult? = message(locale, id)?.let {
        Mf2Formatter.formatMessageToParts(it, arguments, locale, functions, onMissingArgument, onFormatError)
    }
}
