import Foundation

/// Parses and formats messages from one immutable reader. Each runtime owns its cache.
public final class MF2CatalogRuntime: Sendable {
    private let catalog: MF2PackedCatalog
    private let cache: ModelCache?

    /// Use zero to parse on every call without retaining models.
    public init(_ catalog: MF2PackedCatalog, cacheCapacity: Int = 1024) throws {
        guard cacheCapacity >= 0 else { throw MF2Error.badOption("Negative cache capacity") }
        self.catalog = catalog
        cache = cacheCapacity == 0 ? nil : ModelCache(capacity: cacheCapacity)
    }

    public func format(
        locale: String,
        id: String,
        arguments: [String: MF2Value] = [:],
        functions: MF2FunctionRegistry = .defaults,
        bidiIsolation: MF2BidiIsolation = .none,
        onMissingArgument: MF2RecoveryHandler? = nil,
        onFormatError: MF2RecoveryHandler? = nil
    ) throws -> MF2FormatResult? {
        try message(locale: locale, id: id)?.format(
            arguments: arguments, locale: locale, functions: functions, bidiIsolation: bidiIsolation,
            onMissingArgument: onMissingArgument, onFormatError: onFormatError)
    }

    public func formatToParts(
        locale: String,
        id: String,
        arguments: [String: MF2Value] = [:],
        functions: MF2FunctionRegistry = .defaults,
        onMissingArgument: MF2RecoveryHandler? = nil,
        onFormatError: MF2RecoveryHandler? = nil
    ) throws -> MF2PartsResult? {
        try message(locale: locale, id: id)?.formatToParts(
            arguments: arguments, locale: locale, functions: functions,
            onMissingArgument: onMissingArgument, onFormatError: onFormatError)
    }

    /// Parses on first use. Swift value semantics allow callers to reuse the model directly.
    public func message(locale: String, id: String) throws -> MF2Message? {
        guard let range = try catalog.range(locale: locale, id: id) else { return nil }
        if let hit = cache?.get(range) { return hit }
        let parsed = parseToModel(try catalog.decode(range))
        guard let model = parsed.model, !parsed.hasDiagnostics else {
            let reason = parsed.diagnostics.first?.message ?? "Invalid MF2 source."
            throw MF2Error.invalidModel("\(locale)/\(id): \(reason)")
        }
        cache?.insert(model, for: range)
        return model
    }

    package func isCached(locale: String, id: String) throws -> Bool {
        guard let range = try catalog.range(locale: locale, id: id) else { return false }
        return cache?.contains(range) ?? false
    }
}

// Only immutable value models leave the lock. Parsing and formatting run outside it.
private final class ModelCache: @unchecked Sendable {
    private typealias Key = Range<Int>
    private struct Entry {
        let model: MF2Message
        var older: Key?
        var newer: Key?
    }

    private let lock = NSLock()
    private let capacity: Int
    private var entries = [Key: Entry]()
    private var oldest: Key?
    private var newest: Key?

    init(capacity: Int) { self.capacity = capacity }

    func contains(_ key: Range<Int>) -> Bool {
        lock.withLock { entries[key] != nil }
    }

    func get(_ key: Range<Int>) -> MF2Message? {
        return lock.withLock {
            guard let entry = entries[key] else { return nil }
            if newest != key {
                unlink(entry, key: key)
                append(entry.model, key: key)
            }
            return entry.model
        }
    }

    func insert(_ model: MF2Message, for key: Range<Int>) {
        lock.withLock {
            guard entries[key] == nil else { return } // A concurrent miss may have populated it.
            if entries.count == capacity, let oldest, let entry = entries[oldest] {
                unlink(entry, key: oldest)
                entries.removeValue(forKey: oldest)
            }
            append(model, key: key)
        }
    }

    private func unlink(_ entry: Entry, key: Key) {
        if let older = entry.older { entries[older]?.newer = entry.newer }
        if let newer = entry.newer { entries[newer]?.older = entry.older }
        if oldest == key { oldest = entry.newer }
        if newest == key { newest = entry.older }
    }

    private func append(_ model: MF2Message, key: Key) {
        if let newest { entries[newest]?.newer = key }
        entries[key] = Entry(model: model, older: newest)
        newest = key
        if oldest == nil { oldest = key }
    }
}
