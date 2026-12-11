package mf2

import (
	"strconv"
	"strings"
	"sync"
	"testing"
)

func TestLocaleDirectionCache(t *testing.T) {
	var wg sync.WaitGroup
	for _, prefix := range []string{"az-IR", "az-Latn-IR", "sd", "sd-IN"} {
		wg.Add(1)
		go func() {
			defer wg.Done()
			want := resolveLocaleIsLtr(prefix)
			for i := range 2 * maxDirectionLocales {
				tag := prefix + "-x-" + strconv.Itoa(i)
				if localeIsLtr(tag) != want || localeIsLtr(prefix) != want {
					t.Errorf("incorrect direction for %s or %s", tag, prefix)
					return
				}
			}
		}()
	}
	wg.Wait()

	long := "en-x-" + strings.Repeat("test-", maxDirectionTagBytes/5) + "test"
	if !localeIsLtr(long) || !localeIsLtr("en") || localeIsLtr("en-Arab") {
		t.Fatal("expected language and explicit script to keep their directions")
	}
	localeDirections.RLock()
	defer localeDirections.RUnlock()
	if _, ok := localeDirections.byTag[long]; ok || len(localeDirections.byTag) > maxDirectionLocales {
		t.Fatal("locale cache exceeded its bounds")
	}
	if ltr, ok := localeDirections.byTag["en-Arab"]; !ok || ltr {
		t.Fatal("missing cached RTL direction")
	}
}
