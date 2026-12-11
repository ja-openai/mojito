use std::cell::RefCell;
use std::collections::HashMap;

pub(crate) fn canonical_locale_key(locale: &str) -> String {
    locale_parts(locale).join("-")
}

#[cfg(test)]
fn locale_lookup_chain(locale: &str) -> Vec<String> {
    structural_lookup_chain(&canonical_locale_key(locale))
}

pub(crate) fn plural_lookup_chain(
    locale: &str,
    parents: &'static [(&'static str, &'static str)],
) -> Vec<String> {
    let mut chain = Vec::new();
    append_plural_lookup_chain(&canonical_locale_key(locale), parents, &mut chain);
    chain
}

fn append_plural_lookup_chain(
    locale: &str,
    parents: &'static [(&'static str, &'static str)],
    chain: &mut Vec<String>,
) {
    let mut current = locale.to_string();
    while !current.is_empty() {
        if chain.iter().any(|candidate| candidate == &current) {
            return;
        }
        chain.push(current.clone());
        if let Some(parent) = parents
            .iter()
            .find(|(child, _)| *child == current)
            .map(|(_, parent)| *parent)
        {
            append_plural_lookup_chain(parent, parents, chain);
        }
        current = structural_parent(&current).unwrap_or_default();
    }
}

#[cfg(test)]
fn structural_lookup_chain(locale: &str) -> Vec<String> {
    let parts: Vec<_> = locale.split('-').filter(|part| !part.is_empty()).collect();
    (1..=parts.len())
        .rev()
        .map(|length| parts[..length].join("-"))
        .collect()
}

fn locale_parts(locale: &str) -> Vec<String> {
    locale
        .trim()
        .replace('_', "-")
        .split('-')
        .filter(|part| !part.is_empty())
        .enumerate()
        .take_while(|(_, part)| part.len() != 1)
        .map(|(index, part)| canonical_subtag(index, part))
        .collect()
}

fn canonical_subtag(index: usize, part: &str) -> String {
    if index == 0 {
        return part.to_ascii_lowercase();
    }
    if part.len() == 4 && part.chars().all(|ch| ch.is_ascii_alphabetic()) {
        let mut chars = part.chars();
        let first = chars
            .next()
            .map(|ch| ch.to_ascii_uppercase())
            .unwrap_or_default();
        let rest = chars.as_str().to_ascii_lowercase();
        return format!("{first}{rest}");
    }
    if (part.len() == 2 && part.chars().all(|ch| ch.is_ascii_alphabetic()))
        || (part.len() == 3 && part.chars().all(|ch| ch.is_ascii_digit()))
    {
        return part.to_ascii_uppercase();
    }
    part.to_ascii_lowercase()
}

fn structural_parent(locale: &str) -> Option<String> {
    locale
        .rsplit_once('-')
        .map(|(parent, _)| parent.to_string())
}

#[cfg(test)]
mod tests {
    use super::{
        canonical_locale_key, locale_is_ltr, locale_lookup_chain, DIRECTIONS, MAX_DIRECTIONS,
    };
    use serde::Deserialize;
    use std::fs;
    use std::path::Path;

    #[derive(Debug, Deserialize)]
    #[serde(rename_all = "camelCase")]
    struct LocaleKeyFixture {
        canonical: Vec<LocaleCanonicalCase>,
        lookup_chains: Vec<LocaleLookupChainCase>,
    }

    #[derive(Debug, Deserialize)]
    struct LocaleCanonicalCase {
        source: String,
        expected: String,
    }

    #[derive(Debug, Deserialize)]
    struct LocaleLookupChainCase {
        source: String,
        expected: Vec<String>,
    }

    #[test]
    fn locale_key_fixtures_pass() {
        let fixture_path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../conformance/fixtures/locale-key/cases.json")
            .canonicalize()
            .expect("locale key fixture exists");
        let fixture: LocaleKeyFixture =
            serde_json::from_str(&fs::read_to_string(&fixture_path).expect("fixture is readable"))
                .expect("fixture parses");
        for item in fixture.canonical {
            assert_eq!(canonical_locale_key(&item.source), item.expected);
        }
        for item in fixture.lookup_chains {
            assert_eq!(locale_lookup_chain(&item.source), item.expected);
        }
    }

    #[test]
    fn directions_keep_full_tags_and_bound_retained_input() {
        assert_eq!(locale_is_ltr("az-IR"), Some(false));
        assert_eq!(locale_is_ltr("az-Latn-IR"), Some(true));
        assert_eq!(locale_is_ltr("und"), None);
        let long_tag = format!("az-IR-x{}", "-abcd".repeat(30));
        assert_eq!(locale_is_ltr(&long_tag), Some(false));
        DIRECTIONS.with_borrow(|cache| {
            assert_eq!(cache.get("und"), Some(&None));
            assert!(!cache.contains_key(&long_tag));
        });
        for n in 0..=MAX_DIRECTIONS {
            assert_eq!(locale_is_ltr(&format!("en-x-{n}")), Some(true));
        }
        DIRECTIONS.with_borrow(|cache| assert!(cache.len() <= MAX_DIRECTIONS));
        assert_eq!(locale_is_ltr("az-IR"), Some(false));
    }
}

const MAX_DIRECTIONS: usize = 128;
const MAX_LOCALE_BYTES: usize = 128;

thread_local! {
    // Use the original tag so hits skip canonicalization and need no shared lock.
    static DIRECTIONS: RefCell<HashMap<String, Option<bool>>> = RefCell::new(HashMap::new());
}

pub(crate) fn locale_is_ltr(locale: &str) -> Option<bool> {
    if locale.len() > MAX_LOCALE_BYTES {
        return resolve_direction(locale);
    }
    DIRECTIONS.with_borrow_mut(|cache| {
        if let Some(&direction) = cache.get(locale) {
            return direction;
        }
        let direction = resolve_direction(locale);
        if cache.len() == MAX_DIRECTIONS {
            cache.clear();
        }
        cache.insert(locale.to_owned(), direction);
        direction
    })
}

fn resolve_direction(locale: &str) -> Option<bool> {
    use crate::locale_direction_data::*;
    fn direction(key: &str, ltr: &str, rtl: &str) -> Option<bool> {
        let token = format!(" {key} ");
        if ltr.contains(&token) {
            Some(true)
        } else if rtl.contains(&token) {
            Some(false)
        } else {
            None
        }
    }
    let canonical = canonical_locale_key(locale);
    let mut parts = canonical.split('-');
    let language = parts.next().filter(|language| !language.is_empty())?;
    let rest: Vec<_> = parts.collect();
    if let Some(script) = rest
        .iter()
        .find(|part| part.len() == 4 && part.bytes().all(|byte| byte.is_ascii_alphabetic()))
    {
        return direction(script, LTR_SCRIPTS, RTL_SCRIPTS);
    }
    let region = rest.iter().find(|part| {
        (part.len() == 2 && part.bytes().all(|byte| byte.is_ascii_alphabetic()))
            || (part.len() == 3 && part.bytes().all(|byte| byte.is_ascii_digit()))
    });
    if let Some(region) = region {
        if let Some(result) = direction(
            &format!("{language}-{region}"),
            LTR_REGION_OVERRIDES,
            RTL_REGION_OVERRIDES,
        ) {
            return Some(result);
        }
    } else if language == "und" {
        return None;
    }
    direction(language, LTR_LANGUAGES, RTL_LANGUAGES)
}
