//go:build unix

package mf2

import (
	"os"
	"syscall"
)

func mapCatalog(file *os.File, size int) ([]byte, error) {
	return syscall.Mmap(int(file.Fd()), 0, size, syscall.PROT_READ, syscall.MAP_PRIVATE)
}

func unmapCatalog(data []byte) error {
	return syscall.Munmap(data)
}
