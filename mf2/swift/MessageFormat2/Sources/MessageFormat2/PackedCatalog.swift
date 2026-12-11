import Foundation

/// An immutable MF2 resource bundle. Publish a new file for updates, never overwrite a mapped file.
public final class MF2PackedCatalog: Sendable {
    public enum CatalogError: Error {
        case invalidCatalog
        case invalidUTF8
    }

    private let data: Data
    // String equality folds canonical equivalents. Catalog names compare byte for byte.
    private let keys: [Data: Int]
    private let locales: [Data: Int]
    private let index: Int
    private let payload: Int

    public convenience init(contentsOf url: URL) throws {
        guard url.isFileURL else { throw CatalogError.invalidCatalog }
        try self.init(data: Data(contentsOf: url, options: .alwaysMapped))
    }

    package init(data: Data) throws {
        guard data.startIndex == 0, data.count >= 20, data.count <= Int32.max,
              data.starts(with: "MF2001\0\0".utf8) || data.starts(with: "RB001\0\0\0".utf8) else {
            throw CatalogError.invalidCatalog
        }
        self.data = data
        let metadataLength = data.word(at: 8)
        guard metadataLength >= 8, metadataLength <= data.count - 12 else {
            throw CatalogError.invalidCatalog
        }
        let end = 12 + metadataLength
        let keyCount = data.word(at: 12)
        let localeCount = data.word(at: 16)
        guard keyCount + localeCount <= (metadataLength - 8) / 4,
              keyCount * localeCount <= (data.count - end) / 8 else {
            throw CatalogError.invalidCatalog
        }
        var cursor = 20
        func names(_ count: Int) throws -> [Data: Int] {
            var result = [Data: Int]()
            for i in 0..<count {
                guard cursor <= end - 4 else { throw CatalogError.invalidCatalog }
                let length = data.word(at: cursor)
                cursor += 4
                guard length <= end - cursor else { throw CatalogError.invalidCatalog }
                let name = data[cursor..<(cursor + length)]
                guard String(data: name, encoding: .utf8) != nil else { throw CatalogError.invalidUTF8 }
                guard result.updateValue(i, forKey: name) == nil else { throw CatalogError.invalidCatalog }
                cursor += length
            }
            return result
        }
        keys = try names(keyCount)
        locales = try names(localeCount)
        guard cursor == end else { throw CatalogError.invalidCatalog }
        index = end
        payload = end + keyCount * localeCount * 8
    }

    /// Exact source lookup. Returns nil for a missing key and preserves empty strings.
    public func source(locale: String, id: String) throws -> String? {
        try range(locale: locale, id: id).map(decode)
    }

    func range(locale: String, id: String) throws -> Range<Int>? {
        guard let row = locales[Data(locale.utf8)], let column = keys[Data(id.utf8)] else { return nil }
        let entry = index + (row * keys.count + column) * 8
        let offset = data.word(at: entry)
        let length = data.word(at: entry + 4)
        if offset == 0 && length == 0 { return nil }
        let start = payload + offset - 1
        guard offset > 0, length <= data.count - start else { throw CatalogError.invalidCatalog }
        return start..<(start + length)
    }

    func decode(_ range: Range<Int>) throws -> String {
        guard let value = String(data: data[range], encoding: .utf8) else { throw CatalogError.invalidUTF8 }
        return value
    }
}

private extension Data {
    // Directory names are variable length, so even the fixed-width table can be unaligned.
    func word(at offset: Int) -> Int {
        withUnsafeBytes { bytes in
            Int(UInt32(littleEndian: bytes.loadUnaligned(fromByteOffset: offset, as: UInt32.self)))
        }
    }
}
