use std::collections::{BTreeMap, HashMap};
use std::sync::{Arc, Mutex};

use crate::{
    format_message_to_parts_with_options, format_message_with_options, parse_to_model, Arguments,
    Diagnostic, FormatOptions, FormatResult, MessageModel, PartsResult,
};

/// Exact lookups into an immutable MF2001 or legacy RB001 snapshot.
/// The caller keeps the borrowed bytes alive. Missing entries return `Ok(None)`.
pub struct PackedCatalog<'a> {
    keys: HashMap<&'a str, usize>,
    locales: HashMap<&'a str, usize>,
    table: &'a [u8],
    payload: &'a [u8],
}

impl<'a> PackedCatalog<'a> {
    /// Borrow the catalog bytes and index only the message IDs and locales.
    pub fn open(mut bytes: &'a [u8]) -> Result<Self, Diagnostic> {
        if bytes.len() > i32::MAX as usize
            || !matches!(take(&mut bytes, 8)?, b"MF2001\0\0" | b"RB001\0\0\0")
        {
            return Err(invalid("Invalid packed catalog size or version"));
        }
        let metadata_len = word(&mut bytes)?;
        let mut metadata = take(&mut bytes, metadata_len)?;
        let key_count = word(&mut metadata)?;
        let locale_count = word(&mut metadata)?;
        let table_len = key_count
            .checked_mul(locale_count)
            .and_then(|cells| cells.checked_mul(8))
            .ok_or_else(|| invalid("Catalog table size overflow"))?;
        let table = take(&mut bytes, table_len)?;
        let keys = names(&mut metadata, key_count)?;
        let locales = names(&mut metadata, locale_count)?;
        if !metadata.is_empty() {
            return Err(invalid("Unexpected trailing metadata"));
        }
        Ok(Self {
            keys,
            locales,
            table,
            payload: bytes,
        })
    }

    /// Borrow the exact source without parsing it.
    pub fn source(&self, locale: &str, id: &str) -> Result<Option<&'a str>, Diagnostic> {
        self.cell(locale, id)?
            .map(|cell| self.read(cell))
            .transpose()
    }

    fn cell(&self, locale: &str, id: &str) -> Result<Option<Cell>, Diagnostic> {
        let (Some(&row), Some(&column)) = (self.locales.get(locale), self.keys.get(id)) else {
            return Ok(None);
        };
        // The full table extent was checked on open.
        let mut entry = &self.table[(row * self.keys.len() + column) * 8..];
        match (word(&mut entry)?, word(&mut entry)?) {
            (0, 0) => Ok(None),
            (0, _) => Err(invalid("Invalid missing entry")),
            (offset, length) => Ok(Some((offset - 1, length))),
        }
    }

    fn read(&self, (start, length): Cell) -> Result<&'a str, Diagnostic> {
        let bytes = self
            .payload
            .get(start..)
            .and_then(|tail| tail.get(..length))
            .ok_or_else(|| invalid("Invalid payload range"))?;
        utf8(bytes)
    }
}

/// Parsing and formatting policy for one catalog. Multiple runtimes can borrow
/// the same reader without sharing cached models.
pub struct CatalogRuntime<'a> {
    catalog: &'a PackedCatalog<'a>,
    capacity: usize,
    cache: Mutex<ModelCache>,
}

impl<'a> CatalogRuntime<'a> {
    /// Cache up to 1,024 successfully parsed messages in this runtime.
    pub fn new(catalog: &'a PackedCatalog<'a>) -> Self {
        Self::with_capacity(catalog, 1024)
    }

    /// Set the model cache capacity. Zero disables caching.
    pub fn with_capacity(catalog: &'a PackedCatalog<'a>, capacity: usize) -> Self {
        Self {
            catalog,
            capacity,
            cache: Mutex::default(),
        }
    }

    /// Resolve a message by exact locale and ID. Identical ranges share a model.
    pub fn message(&self, locale: &str, id: &str) -> Result<Option<Arc<MessageModel>>, Diagnostic> {
        let Some(cell) = self.catalog.cell(locale, id)? else {
            return Ok(None);
        };
        if self.capacity > 0 {
            if let Some(model) = self.cache.lock().unwrap().get(cell) {
                return Ok(Some(model));
            }
        }

        // Neither paging in a new source nor running a formatter holds the lock.
        let parsed = parse_to_model(self.catalog.read(cell)?);
        if let Some(error) = parsed.diagnostics.into_iter().next() {
            return Err(error);
        }
        let model = Arc::new(parsed.model.ok_or_else(|| invalid("Missing MF2 model"))?);
        if self.capacity > 0 {
            let mut cache = self.cache.lock().unwrap();
            if let Some(existing) = cache.get(cell) {
                return Ok(Some(existing));
            }
            cache.insert(cell, Arc::clone(&model), self.capacity);
        }
        Ok(Some(model))
    }

    pub fn format(
        &self,
        locale: &str,
        id: &str,
        arguments: impl Into<Arguments>,
    ) -> Result<Option<FormatResult>, Diagnostic> {
        self.format_with_options(id, arguments, &FormatOptions::new(locale))
    }

    /// Use `options.locale` for both the exact lookup and formatting.
    pub fn format_with_options(
        &self,
        id: &str,
        arguments: impl Into<Arguments>,
        options: &FormatOptions<'_>,
    ) -> Result<Option<FormatResult>, Diagnostic> {
        self.message(options.locale, id)?
            .map(|model| format_message_with_options(&model, arguments, options))
            .transpose()
    }

    pub fn format_to_parts(
        &self,
        locale: &str,
        id: &str,
        arguments: impl Into<Arguments>,
    ) -> Result<Option<PartsResult>, Diagnostic> {
        self.format_to_parts_with_options(id, arguments, &FormatOptions::new(locale))
    }

    /// Use `options.locale` for both the exact lookup and formatting.
    pub fn format_to_parts_with_options(
        &self,
        id: &str,
        arguments: impl Into<Arguments>,
        options: &FormatOptions<'_>,
    ) -> Result<Option<PartsResult>, Diagnostic> {
        self.message(options.locale, id)?
            .map(|model| format_message_to_parts_with_options(&model, arguments, options))
            .transpose()
    }
}

fn invalid(message: &str) -> Diagnostic {
    Diagnostic::new("invalid-catalog", message, 0, 0)
}

fn take<'a>(bytes: &mut &'a [u8], length: usize) -> Result<&'a [u8], Diagnostic> {
    let (head, rest) = bytes
        .split_at_checked(length)
        .ok_or_else(|| invalid("Truncated catalog"))?;
    *bytes = rest;
    Ok(head)
}

fn word(bytes: &mut &[u8]) -> Result<usize, Diagnostic> {
    Ok(u32::from_le_bytes(take(bytes, 4)?.try_into().unwrap()) as usize)
}

fn utf8(bytes: &[u8]) -> Result<&str, Diagnostic> {
    std::str::from_utf8(bytes).map_err(|_| invalid("Invalid UTF-8 in catalog"))
}

fn names<'a>(bytes: &mut &'a [u8], count: usize) -> Result<HashMap<&'a str, usize>, Diagnostic> {
    let mut index = HashMap::new();
    for i in 0..count {
        let length = word(bytes)?;
        if index.insert(utf8(take(bytes, length)?)?, i).is_some() {
            return Err(invalid("Duplicate catalog name"));
        }
    }
    Ok(index)
}

// Include length to distinguish an empty message from another at the same offset.
type Cell = (usize, usize);

#[derive(Default)]
struct ModelCache {
    entries: HashMap<Cell, (u64, Arc<MessageModel>)>,
    recency: BTreeMap<u64, Cell>,
    clock: u64,
}

impl ModelCache {
    fn get(&mut self, cell: Cell) -> Option<Arc<MessageModel>> {
        let (time, model) = self.entries.get_mut(&cell)?;
        if *time != self.clock {
            self.recency.remove(time);
            self.clock += 1;
            *time = self.clock;
            self.recency.insert(*time, cell);
        }
        Some(Arc::clone(model))
    }

    fn insert(&mut self, cell: Cell, model: Arc<MessageModel>, capacity: usize) {
        if self.entries.len() == capacity {
            let (_, oldest) = self.recency.pop_first().unwrap();
            self.entries.remove(&oldest);
        }
        self.clock += 1;
        self.entries.insert(cell, (self.clock, model));
        self.recency.insert(self.clock, cell);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::FormattedPart;

    fn fixture() -> Vec<u8> {
        std::fs::read("../../conformance/packed/catalog.mf2rb").unwrap()
    }

    #[test]
    fn recognizes_only_supported_bundle_headers() {
        let mut current = fixture();
        assert_eq!(&current[..8], b"MF2001\0\0");
        let mut legacy = std::fs::read("../../conformance/packed/catalog.i18n").unwrap();
        assert_eq!(&legacy[..8], b"RB001\0\0\0");
        let catalog = PackedCatalog::open(&legacy).unwrap();
        assert_eq!(catalog.source("fr", "save").unwrap(), Some("Enregistrer"));
        for bytes in [&mut current, &mut legacy] {
            bytes[7] = 1;
            assert!(PackedCatalog::open(bytes).is_err());
        }
        current[..8].copy_from_slice(b"MF2002\0\0");
        assert!(PackedCatalog::open(&current).is_err());
    }

    #[test]
    fn exact_sources_without_a_runtime() -> Result<(), Diagnostic> {
        let bytes = fixture();
        let catalog = PackedCatalog::open(&bytes)?;
        assert_eq!(catalog.source("en", "café")?, Some("☕"));
        assert_eq!(catalog.source("en", "cafe\u{301}")?, None);
        assert_eq!(catalog.source("fr", "共有")?, Some("𐐷 café 😀"));
        assert_eq!(catalog.source("en", "empty")?, Some(""));
        assert_eq!(catalog.source("en", "bad")?, Some("Hello {"));
        assert_eq!(catalog.source("EN", "plain")?, None);
        assert_eq!(catalog.source("en", "undefined")?, None);
        assert_eq!(catalog.source("fr", "save")?, Some("Enregistrer"));
        assert_eq!(catalog.source("fr", "plain")?, None);
        Ok(())
    }

    #[test]
    fn formatting_uses_fresh_arguments_and_locale() -> Result<(), Diagnostic> {
        let bytes = fixture();
        let catalog = PackedCatalog::open(&bytes)?;
        let runtime = CatalogRuntime::new(&catalog);
        assert_eq!(runtime.format("en", "save", Arguments::new())?, None);
        assert!(runtime.format("en", "bad", Arguments::new()).is_err());
        assert!(runtime.cache.lock().unwrap().entries.is_empty());

        let greeting = runtime
            .format("en", "greeting", [("name", "Jean")])?
            .unwrap();
        assert_eq!(greeting.value, "Hello Jean!");
        let parts = runtime
            .format_to_parts("en", "same", [("name", "Ada")])?
            .unwrap();
        assert!(
            matches!(&parts.parts[1], FormattedPart::Expression { value, .. } if value == "Ada")
        );
        assert_eq!(
            runtime
                .format("en", "empty", Arguments::new())?
                .unwrap()
                .value,
            ""
        );
        assert_eq!(
            runtime.format("en", "count", [("n", 0)])?.unwrap().value,
            "other"
        );
        assert_eq!(
            runtime.format("fr", "count", [("n", 0)])?.unwrap().value,
            "one"
        );
        assert!(Arc::ptr_eq(
            &runtime.message("en", "count")?.unwrap(),
            &runtime.message("fr", "count")?.unwrap(),
        ));
        assert_eq!(runtime.cache.lock().unwrap().entries.len(), 3);
        Ok(())
    }

    #[test]
    fn runtimes_are_independent_and_only_cache_successes() {
        let bytes = fixture();
        let catalog = PackedCatalog::open(&bytes).unwrap();
        let a = CatalogRuntime::with_capacity(&catalog, 2);
        let b = CatalogRuntime::new(&catalog);
        let disabled = CatalogRuntime::with_capacity(&catalog, 0);
        let value = |rt: &CatalogRuntime, id| rt.message("en", id).unwrap().unwrap();
        let greeting = value(&a, "greeting");
        let other = value(&b, "greeting");
        assert!(!Arc::ptr_eq(&greeting, &other));
        // The empty string and greeting share their start offset in the fixture.
        assert!(!Arc::ptr_eq(&other, &value(&b, "empty")));
        assert!(!Arc::ptr_eq(
            &value(&disabled, "same"),
            &value(&disabled, "same")
        ));
        assert_eq!(disabled.cache.lock().unwrap().entries.len(), 0);

        let plain = value(&a, "plain");
        assert!(Arc::ptr_eq(&greeting, &value(&a, "same")));
        assert!(a.message("en", "bad").is_err());
        assert!(a.message("en", "bad").is_err());
        assert!(a.message("fr", "same").unwrap().is_none());
        assert_eq!(a.cache.lock().unwrap().entries.len(), 2);
        value(&a, "count");
        assert!(Arc::ptr_eq(&greeting, &value(&a, "greeting")));
        assert!(!Arc::ptr_eq(&plain, &value(&a, "plain")));
        assert!(Arc::ptr_eq(&other, &value(&b, "same")));
    }

    #[test]
    fn identical_ranges_in_different_snapshots_stay_independent() {
        let bytes = fixture();
        let mut updated = bytes.clone();
        let first = PackedCatalog::open(&bytes).unwrap();
        let old = CatalogRuntime::new(&first);
        let text = updated.windows(4).position(|w| w == b"Save").unwrap();
        updated[text..text + 4].copy_from_slice(b"Edit");
        let second = PackedCatalog::open(&updated).unwrap();
        let new = CatalogRuntime::new(&second);
        for (runtime, label) in [(&old, "Save"), (&new, "Edit"), (&old, "Save")] {
            let result = runtime
                .format("en", "plain", Arguments::new())
                .unwrap()
                .unwrap();
            assert_eq!(result.value, label);
        }
    }

    #[test]
    fn reject_malformed_index_and_check_payload_lazily() {
        let bytes = fixture();
        let catalog = PackedCatalog::open(&bytes).unwrap();
        let payload = bytes.len() - catalog.payload.len();
        let table = payload - catalog.table.len();
        for end in 0..payload {
            assert!(PackedCatalog::open(&bytes[..end]).is_err());
        }
        let mut malformed = bytes.clone();
        for index in [0, 5, 11, 15, 19, 23, 24] {
            malformed[index] = 0xff;
            assert!(PackedCatalog::open(&malformed).is_err());
            malformed[index] = bytes[index];
        }
        // Replace the second locale with a duplicate of the first.
        malformed[table - 2..table].copy_from_slice(b"en");
        assert!(PackedCatalog::open(&malformed).is_err());

        let key = "greeting";
        let entry = table + catalog.keys[key] * 8;
        let offset = catalog.cell("en", key).unwrap().unwrap().0;
        for (index, value) in [
            (entry, 0),
            (entry + 3, 255),
            (entry + 7, 255),
            (payload + offset, 255),
        ] {
            let mut invalid = bytes.clone();
            invalid[index] = value;
            let snapshot = PackedCatalog::open(&invalid).unwrap();
            assert_eq!(snapshot.source("en", "plain").unwrap(), Some("Save"));
            assert_eq!(
                snapshot.source("en", key).unwrap_err().code,
                "invalid-catalog"
            );
        }
    }
}
