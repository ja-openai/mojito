//go:build !unix

package mf2

import (
	"io"
	"os"
)

// Keep the same reader on platforms without Unix mmap.
func mapCatalog(file *os.File, size int) ([]byte, error) {
	data := make([]byte, size)
	_, err := io.ReadFull(file, data)
	return data, err
}

func unmapCatalog([]byte) error { return nil }
