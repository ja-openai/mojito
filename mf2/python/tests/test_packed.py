from pathlib import Path
from struct import pack
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

from mojito_mf2 import CatalogRuntime, MF2Error, PackedCatalog, parse_to_model


CATALOG = Path(__file__).resolve().parents[2] / "conformance/packed/catalog.mf2rb"


class PackedCatalogTest(unittest.TestCase):
    def test_legacy_header(self) -> None:
        with PackedCatalog.open(CATALOG.with_name("catalog.i18n")) as legacy:
            self.assertEqual("Hello {$name}!", legacy.source("en", "greeting"))

    def test_exact_lookup_and_per_call_formatting(self) -> None:
        with PackedCatalog.open(CATALOG) as catalog:
            self.assertEqual("𐐷 café 😀", catalog.source("fr", "共有"))
            self.assertEqual("☕", catalog.source("en", "café"))
            self.assertIsNone(catalog.source("en", "cafe\u0301"))
            self.assertIsNone(catalog.source("fr-CA", "greeting"))
            self.assertIsNone(catalog.source("fr", "plain"))
            self.assertEqual("", catalog.source("en", "empty"))
            runtime = CatalogRuntime(catalog)
            self.assertIsNone(runtime.format("fr", "plain"))
            self.assertIsNone(runtime.format_to_parts("en", "unknown"))
            self.assertEqual("", runtime.format("en", "empty").value)
            model = runtime.message("en", "greeting")
            model["pattern"].clear()
            self.assertEqual("Hello Ada!", runtime.format("en", "greeting", {"name": "Ada"}).value)
            self.assertEqual("Bea", runtime.format_to_parts("en", "same", {"name": "Bea"}).parts[1]["value"])
            recovered = runtime.format("en", "same", on_missing_argument=lambda _: "?")
            self.assertEqual("Hello ?!", recovered.value)
            self.assertTrue(recovered.has_errors)
            self.assertEqual("other", runtime.format("en", "count", {"n": 0}).value)
            self.assertEqual("one", runtime.format("fr", "count", {"n": 0}).value)
        catalog.close()
        with self.assertRaises(ValueError):
            catalog.source("en", "count")
        with self.assertRaises(ValueError):
            runtime.format("en", "count")

    def test_independent_runtimes_check_lru_before_decoding(self) -> None:
        with PackedCatalog(CATALOG) as catalog, patch.object(
            catalog, "_decode", wraps=catalog._decode
        ) as decode:
            first = CatalogRuntime(catalog, cache_capacity=2)
            second = CatalogRuntime(catalog)
            disabled = CatalogRuntime(catalog, cache_capacity=0)
            first.format("en", "greeting")
            first.format("en", "empty")  # Same start as greeting but a different length.
            first.format_to_parts("en", "same")
            self.assertEqual(2, decode.call_count)
            first.format("en", "count", {"n": 0})
            first.format("fr", "count", {"n": 0})
            first.format("en", "greeting")
            self.assertEqual(3, decode.call_count)
            first.format("en", "empty")  # The "same" hit promoted greeting over empty.
            self.assertEqual(4, decode.call_count)
            second.format("en", "empty")
            self.assertEqual(5, decode.call_count)
            disabled.format("en", "empty")
            disabled.format("en", "empty")
            self.assertEqual(7, decode.call_count)
            with self.assertRaises(ValueError):
                CatalogRuntime(catalog, cache_capacity=-1)

    def test_bad_pattern_is_lazy_and_never_cached(self) -> None:
        with PackedCatalog.open(CATALOG) as catalog:
            runtime = CatalogRuntime(catalog)
            with patch("mojito_mf2.packed.parse_to_model", wraps=parse_to_model) as parse:
                self.assertEqual("Hello {", catalog.source("en", "bad"))
                self.assertEqual(0, parse.call_count)
                for _ in range(2):
                    with self.assertRaisesRegex(MF2Error, "unclosed-placeholder"):
                        runtime.format("en", "bad")
                self.assertEqual(2, parse.call_count)

    def test_metadata_is_checked_on_open_and_ranges_on_access(self) -> None:
        original = CATALOG.read_bytes()
        with TemporaryDirectory() as directory:
            path = Path(directory) / "invalid.mf2rb"
            for malformed in (
                original[:10],
                b"BAD" + original[3:],
                b"MF2002\0\0" + original[8:],
                b"MF2001\0!" + original[8:],
                b"RB001\0\0!" + original[8:],
                original[:8] + pack("<I", 0xFFFFFFFF) + original[12:],
                original[:12] + pack("<II", 2**31, 2**31) + original[20:],
                original.replace(b"same", b"save"),
                original.replace(b"same", b"sam\xff"),
            ):
                path.write_bytes(malformed)
                with self.assertRaises(ValueError):
                    PackedCatalog.open(path)
            table = 12 + int.from_bytes(original[8:12], "little")
            for entry in (pack("<II", 0, 1), pack("<II", 0xFFFFFFFF, 1), pack("<II", 1, 0xFFFFFFFF)):
                path.write_bytes(original[:table] + entry + original[table + 8 :])
                with PackedCatalog.open(path) as catalog:
                    self.assertEqual("Save", catalog.source("en", "plain"))
                    with self.assertRaises(ValueError):
                        catalog.source("en", "bad")
            path.write_bytes(original.replace(b"Save", b"Sav\xff"))
            with PackedCatalog.open(path) as catalog:
                with self.assertRaises(UnicodeDecodeError):
                    CatalogRuntime(catalog).format("en", "plain")
