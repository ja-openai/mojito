package mf2

import (
	"container/list"
	"errors"
	"sync"
)

// CatalogRuntime parses and formats messages from a single immutable catalog.
// Multiple runtimes can share one reader. Each runtime owns its own LRU and
// supports concurrent use. Do not copy a runtime.
type CatalogRuntime struct {
	catalog  *PackedCatalog
	capacity int
	mu       sync.Mutex
	cache    map[packedCell]*list.Element
	recent   list.List
}

type cachedMessage struct {
	cell  packedCell
	model Model
}

// NewCatalogRuntime retains up to 1,024 parsed messages by default.
// Pass zero to disable caching. The caller owns the catalog and its lifetime.
func NewCatalogRuntime(catalog *PackedCatalog, cacheCapacity ...int) (*CatalogRuntime, error) {
	if catalog == nil {
		return nil, errors.New("mf2: missing packed catalog")
	}
	if len(cacheCapacity) > 1 {
		return nil, errors.New("mf2: expected at most one cache capacity")
	}
	capacity := 1024
	if len(cacheCapacity) == 1 {
		capacity = cacheCapacity[0]
	}
	if capacity < 0 {
		return nil, errors.New("mf2: negative cache capacity")
	}
	r := &CatalogRuntime{catalog: catalog, capacity: capacity}
	if capacity > 0 {
		r.cache = make(map[packedCell]*list.Element)
	}
	return r, nil
}

// cachedModel promotes a hit. On a miss, insert only if a parsed model
// is available. A concurrent parse of the same range reuses the first entry.
func (r *CatalogRuntime) cachedModel(cell packedCell, parsed Model) Model {
	if r.capacity == 0 {
		return parsed
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	if hit := r.cache[cell]; hit != nil {
		r.recent.MoveToFront(hit)
		return hit.Value.(cachedMessage).model
	}
	if parsed != nil {
		r.cache[cell] = r.recent.PushFront(cachedMessage{cell, parsed})
		if len(r.cache) > r.capacity {
			old := r.recent.Remove(r.recent.Back()).(cachedMessage)
			delete(r.cache, old.cell)
		}
	}
	return parsed
}

func (r *CatalogRuntime) model(locale, id string) (Model, error) {
	cell, err := r.catalog.cell(locale, id)
	if err != nil {
		return nil, err
	}
	if model := r.cachedModel(cell, nil); model != nil {
		return model, nil
	}
	// Decode and parse outside the cache lock so independent misses can overlap.
	source, err := r.catalog.decode(cell)
	if err != nil {
		return nil, err
	}
	parsed := ParseToModel(source)
	if parsed.HasDiagnostics {
		d := parsed.Diagnostics[0]
		return nil, mf2Error(d.Code, d.Message)
	}
	return r.cachedModel(cell, parsed.Model), nil
}

// Message returns a caller-owned model. Format and FormatToParts use the
// internal model directly, without copying it on each render.
func (r *CatalogRuntime) Message(locale, id string) (Model, error) {
	model, err := r.model(locale, id)
	if err != nil || r.capacity == 0 {
		return model, err
	}
	return copyParsedValue(map[string]any(model)).(map[string]any), nil
}

func copyParsedValue(value any) any {
	switch v := value.(type) {
	case map[string]any:
		fields := make(map[string]any, len(v))
		for key, child := range v {
			fields[key] = copyParsedValue(child)
		}
		return fields
	case []any:
		items := make([]any, len(v))
		for i, child := range v {
			items[i] = copyParsedValue(child)
		}
		return items
	default:
		return value
	}
}

// Format uses the exact message locale, overriding options.Locale. Lookup and
// parsing failures return an error. Formatting diagnostics stay in FormatResult.
func (r *CatalogRuntime) Format(locale, id string, arguments map[string]any, options Options) (FormatResult, error) {
	model, err := r.model(locale, id)
	if err != nil {
		return FormatResult{}, err
	}
	options.Locale = locale
	return FormatMessage(model, arguments, options), nil
}

// FormatToParts has the same lookup and error behavior as Format.
func (r *CatalogRuntime) FormatToParts(locale, id string, arguments map[string]any, options Options) (PartsResult, error) {
	model, err := r.model(locale, id)
	if err != nil {
		return PartsResult{}, err
	}
	options.Locale = locale
	return FormatMessageToParts(model, arguments, options), nil
}
