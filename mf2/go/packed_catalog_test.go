package mf2

import (
	"bytes"
	"encoding/binary"
	"errors"
	"os"
	"path/filepath"
	"sync"
	"testing"
)

const packedFixture = "../conformance/packed/catalog.mf2rb"

func testCatalog(t *testing.T) *PackedCatalog {
	t.Helper()
	c, err := OpenPackedCatalog(packedFixture)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() {
		if err := c.Close(); err != nil {
			t.Error(err)
		}
	})
	return c
}

func testRuntime(t *testing.T, catalog *PackedCatalog, capacity ...int) *CatalogRuntime {
	t.Helper()
	r, err := NewCatalogRuntime(catalog, capacity...)
	if err != nil {
		t.Fatal(err)
	}
	return r
}

func TestPackedCatalogLegacy(t *testing.T) {
	c, err := OpenPackedCatalog("../conformance/packed/catalog.i18n")
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	if got, err := c.Source("fr", "save"); err != nil || got != "Enregistrer" {
		t.Fatalf("legacy lookup: %q, %v", got, err)
	}
}

func TestPackedCatalog(t *testing.T) {
	c := testCatalog(t)
	for _, locale := range []string{"en", "fr"} {
		for id, want := range readFixture(t, "../conformance/packed/source/"+locale+".json") {
			if got, err := c.Source(locale, id); err != nil || got != want {
				t.Fatalf("%s/%s: got %q, %v; want %q", locale, id, got, err, want)
			}
		}
	}
	for _, miss := range [][2]string{{"fr", "empty"}, {"FR", "save"}, {"en", "cafe\u0301"}, {"en", "missing"}} {
		if _, err := c.Source(miss[0], miss[1]); !errors.Is(err, ErrMessageNotFound) {
			t.Fatalf("%v: expected exact miss, got %v", miss, err)
		}
	}
	r := testRuntime(t, c)
	if _, err := r.Format("en", "save", nil, Options{}); !errors.Is(err, ErrMessageNotFound) {
		t.Fatalf("expected missing translation, got %v", err)
	}
	if _, err := r.Format("en", "bad", nil, Options{}); err == nil || len(r.cache) != 0 {
		t.Fatalf("invalid pattern must fail without populating cache: %v", err)
	}
	for _, tc := range []struct{ locale, want string }{{"en", "other"}, {"fr", "one"}} {
		result, err := r.Format(tc.locale, "count", map[string]any{"n": 0}, Options{Locale: "en"})
		if err != nil || !result.Ok() || result.Value != tc.want {
			t.Fatalf("plural %s: %+v, %v", tc.locale, result, err)
		}
	}
	if len(r.cache) != 1 || r.capacity != 1024 {
		t.Fatal("shared pattern should occupy one slot in the default cache")
	}
	parts, err := r.FormatToParts("fr", "greeting", map[string]any{"name": "Ada"}, Options{})
	if err != nil || !parts.Ok() || len(parts.Parts) != 3 || parts.Parts[1]["value"] != "Ada" {
		t.Fatalf("parts: %+v, %v", parts, err)
	}
	result, err := r.Format("fr", "greeting", nil, Options{})
	if err != nil || !result.HasErrors() {
		t.Fatalf("missing argument should retain formatter diagnostics: %+v, %v", result, err)
	}
}

func TestCatalogRuntimeLRU(t *testing.T) {
	c := testCatalog(t)
	if _, err := NewCatalogRuntime(c, -1); err == nil {
		t.Fatal("negative capacity was accepted")
	}
	if _, err := NewCatalogRuntime(nil); err == nil {
		t.Fatal("nil catalog was accepted")
	}
	if _, err := NewCatalogRuntime(c, 1, 2); err == nil {
		t.Fatal("multiple capacities were accepted")
	}
	independent := testRuntime(t, c, 1)
	r := testRuntime(t, c, 2)
	disabled := testRuntime(t, c, 0)
	for _, runtime := range []*CatalogRuntime{r, disabled} {
		for _, tc := range []struct{ id, name, want string }{
			{"greeting", "Ada", "Hello Ada!"},
			{"empty", "", ""},
			{"same", "Jo", "Hello Jo!"},
			{"plain", "", "Save"},
		} {
			result, err := runtime.Format("en", tc.id, map[string]any{"name": tc.name}, Options{})
			if err != nil || !result.Ok() || result.Value != tc.want {
				t.Fatalf("%s: %+v, %v", tc.id, result, err)
			}
		}
	}
	greeting, _ := c.cell("en", "greeting")
	plain, _ := c.cell("en", "plain")
	if len(r.cache) != 2 || r.cache[greeting] == nil || r.cache[plain] == nil {
		t.Fatal("expected repeated source to promote original greeting")
	}
	if len(disabled.cache) != 0 || len(independent.cache) != 0 {
		t.Fatal("runtimes unexpectedly share cached models")
	}
	if _, err := independent.Message("en", "empty"); err != nil {
		t.Fatal(err)
	}
	if len(independent.cache) != 1 || r.cache[greeting] == nil || r.cache[plain] == nil {
		t.Fatal("independent runtime affected original cache")
	}
}

func TestCatalogRuntimeCallerOwnsMessage(t *testing.T) {
	c := testCatalog(t)
	r := testRuntime(t, c)
	msg, err := r.Message("en", "greeting")
	if err != nil {
		t.Fatal(err)
	}
	pattern := msg["pattern"].([]any)
	pattern[0] = "Changed "
	pattern[1].(map[string]any)["arg"].(map[string]any)["name"] = "new"
	result, err := r.Format("en", "same", map[string]any{"name": "Jo"}, Options{})
	if err != nil || result.Value != "Hello Jo!" {
		t.Fatalf("mutated cached model: %+v, %v", result, err)
	}
}

func TestPackedCatalogConcurrentClose(t *testing.T) {
	c := testCatalog(t)
	r := testRuntime(t, c, 1)
	if _, err := r.Message("en", "greeting"); err != nil {
		t.Fatal(err)
	}
	var wg sync.WaitGroup
	for i := range 8 {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for range 100 {
				got, err := r.Format("en", "greeting", map[string]any{"name": "Jo"}, Options{})
				if errors.Is(err, os.ErrClosed) {
					return
				}
				if err != nil || got.Value != "Hello Jo!" {
					t.Errorf("concurrent format: %+v, %v", got, err)
					return
				}
				if i == 0 {
					if err := c.Close(); err != nil {
						t.Error(err)
					}
					return
				}
			}
		}()
	}
	wg.Wait()
	if _, err := r.Message("en", "greeting"); !errors.Is(err, os.ErrClosed) {
		t.Fatalf("served cached message after close: %v", err)
	}
	if _, err := c.Source("en", "greeting"); !errors.Is(err, os.ErrClosed) {
		t.Fatalf("read after close: %v", err)
	}
}

func TestPackedCatalogCorruption(t *testing.T) {
	data, err := os.ReadFile(packedFixture)
	if err != nil {
		t.Fatal(err)
	}
	table := 12 + int(binary.LittleEndian.Uint32(data[8:]))
	open := func(data []byte) (*PackedCatalog, error) {
		path := filepath.Join(t.TempDir(), "broken.mf2rb")
		if err := os.WriteFile(path, data, 0600); err != nil {
			t.Fatal(err)
		}
		return OpenPackedCatalog(path)
	}
	for _, malformed := range [][]byte{
		data[:10], data[:table],
		append([]byte("MF2002\x00\x00"), data[8:]...),
		append([]byte("MF2001\x00X"), data[8:]...),
		append([]byte("RB001\x00\x00X"), data[8:]...),
		append([]byte("RB002\x00\x00\x00"), data[8:]...),
		bytes.Replace(data, []byte("same"), []byte("save"), 1),
		bytes.Replace(data, []byte("café"), []byte("caf\xff\xff"), 1),
	} {
		if c, err := open(malformed); err == nil {
			c.Close()
			t.Fatal("accepted malformed header or index")
		}
	}
	// The first cell is en/bad. A malformed range must not prevent other lookups.
	badOffset := bytes.Clone(data)
	binary.LittleEndian.PutUint32(badOffset[table:], 0)
	badLength := bytes.Clone(data)
	binary.LittleEndian.PutUint32(badLength[table+4:], 0xffffffff)
	for _, malformed := range [][]byte{badOffset, badLength} {
		c, err := open(malformed)
		if err != nil {
			t.Fatal(err)
		}
		defer c.Close()
		if s, err := c.Source("en", "plain"); err != nil || s != "Save" {
			t.Fatalf("unrelated entry: %q, %v", s, err)
		}
		if _, err := c.Source("en", "bad"); err == nil || errors.Is(err, ErrMessageNotFound) {
			t.Fatalf("expected invalid range, got %v", err)
		}
	}
	for _, malformed := range [][]byte{
		data[:bytes.Index(data, []byte("😀"))],
		bytes.Replace(data, []byte("😀"), []byte("\xff\xff\xff\xff"), 1),
	} {
		c, err := open(malformed)
		if err != nil {
			t.Fatalf("payload should be checked lazily: %v", err)
		}
		defer c.Close()
		if _, err := c.Source("fr", "共有"); err == nil || errors.Is(err, ErrMessageNotFound) {
			t.Fatalf("expected invalid payload, got %v", err)
		}
	}
}
