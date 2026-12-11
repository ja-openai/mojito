package mf2

import (
	"encoding/binary"
	"errors"
	"os"
	"sync"
	"unicode/utf8"
)

// ErrMessageNotFound indicates an exact miss, including an unknown locale.
var ErrMessageNotFound = errors.New("mf2: message not found in packed catalog")

// PackedCatalog is an immutable MF2001 or legacy RB001 snapshot. Its methods are safe for
// concurrent calls. Do not copy the catalog or modify the file while open.
type PackedCatalog struct {
	mu             sync.RWMutex // protects the mapping lifetime, including during reads
	data           []byte
	keys, locales  map[string]int
	table, payload int
}

// A packedCell keeps both the one-based payload offset and the length.
// Empty and non-empty messages can share the same starting offset.
type packedCell uint64

// OpenPackedCatalog opens a read-only catalog. Call Close when finished to release the mapping.
func OpenPackedCatalog(path string) (*PackedCatalog, error) {
	f, err := os.Open(path)
	if err != nil {
		return nil, err
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil {
		return nil, err
	}
	if !info.Mode().IsRegular() || info.Size() < 20 || info.Size() >= 1<<31 {
		return nil, errors.New("mf2: invalid packed catalog size")
	}
	data, err := mapCatalog(f, int(info.Size()))
	if err != nil {
		return nil, err
	}
	c := &PackedCatalog{data: data}
	if err := c.readIndex(); err != nil {
		return nil, errors.Join(err, c.Close())
	}
	return c, nil
}

func (c *PackedCatalog) readIndex() error {
	data := c.data
	size := binary.LittleEndian.Uint32(data[8:])
	magic := string(data[:8])
	if (magic != "MF2001\x00\x00" && magic != "RB001\x00\x00\x00") || size < 8 || size > uint32(len(data)-12) {
		return errors.New("mf2: invalid packed catalog header")
	}
	c.table = 12 + int(size)
	keys := uint64(binary.LittleEndian.Uint32(data[12:]))
	locales := uint64(binary.LittleEndian.Uint32(data[16:]))
	// Check minimum name sizes before multiplication or allocating maps.
	if 4*(keys+locales) > uint64(size-8) || keys*locales*8 > uint64(len(data)-c.table) {
		return errors.New("mf2: invalid packed catalog dimensions")
	}
	c.payload = c.table + int(keys*locales*8)
	c.keys = make(map[string]int)
	c.locales = make(map[string]int)
	names := data[20:c.table]
	for i := uint64(0); i < keys+locales; i++ {
		if len(names) < 4 {
			return errors.New("mf2: truncated packed catalog name")
		}
		size := binary.LittleEndian.Uint32(names)
		names = names[4:]
		if size > uint32(len(names)) || !utf8.Valid(names[:size]) {
			return errors.New("mf2: invalid packed catalog name")
		}
		name := string(names[:size])
		names = names[size:]
		index := c.keys
		if i >= keys {
			index = c.locales
		}
		if _, exists := index[name]; exists {
			return errors.New("mf2: duplicate packed catalog name")
		}
		index[name] = len(index)
	}
	if len(names) != 0 {
		return errors.New("mf2: trailing packed catalog metadata")
	}
	return nil
}

// Close releases the mapping. All subsequent lookups, including cached ones, return os.ErrClosed.
func (c *PackedCatalog) Close() error {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.data == nil {
		return nil
	}
	err := unmapCatalog(c.data)
	c.data, c.keys, c.locales = nil, nil, nil
	return err
}

func (c *PackedCatalog) cell(locale, id string) (packedCell, error) {
	c.mu.RLock()
	defer c.mu.RUnlock()
	if c.data == nil {
		return 0, os.ErrClosed
	}
	row, hasLocale := c.locales[locale]
	col, hasID := c.keys[id]
	if !hasLocale || !hasID {
		return 0, ErrMessageNotFound
	}
	entry := c.table + 8*(row*len(c.keys)+col)
	cell := packedCell(binary.LittleEndian.Uint64(c.data[entry:]))
	if cell == 0 {
		return 0, ErrMessageNotFound
	}
	return cell, nil
}

func (c *PackedCatalog) decode(cell packedCell) (string, error) {
	c.mu.RLock()
	defer c.mu.RUnlock()
	if c.data == nil {
		return "", os.ErrClosed
	}
	offset, size := uint32(cell), uint32(cell>>32)
	if offset == 0 || uint64(offset-1)+uint64(size) > uint64(len(c.data)-c.payload) {
		return "", errors.New("mf2: invalid packed catalog range")
	}
	start := c.payload + int(offset-1)
	b := c.data[start : start+int(size)]
	if !utf8.Valid(b) {
		return "", errors.New("mf2: invalid UTF-8 in packed message")
	}
	return string(b), nil // detach from the mapping before releasing the read lock
}

// Source returns the exact UTF-8 source, without parsing or locale fallback.
func (c *PackedCatalog) Source(locale, id string) (string, error) {
	cell, err := c.cell(locale, id)
	if err != nil {
		return "", err
	}
	return c.decode(cell)
}
