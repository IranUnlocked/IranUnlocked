package geoip

import (
	"encoding/binary"
	"fmt"
	"math"
	"net"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"
)

// CDN provider tags in geoip.dat to treat separately.
var cdnTags = map[string]bool{"CLOUDFLARE": true, "CLOUDFRONT": true, "FASTLY": true}

// range32 represents a contiguous IPv4 range (sign-flipped for binary search with signed compare).
type range32 struct {
	start int32
	end   int32
	code  int16
}

// GeoIP provides offline IPv4 -> country lookups from xray's geoip.dat protobuf.
type GeoIP struct {
	ranges    []range32
	cdnRanges []range32
	codeNames []string
}

var (
	instance *GeoIP
	mu       sync.Mutex
)

// Get returns the singleton GeoIP instance, loading from geoip.dat in dataDir.
func Get(dataDir string) *GeoIP {
	mu.Lock()
	defer mu.Unlock()
	if instance != nil {
		return instance
	}
	dat := filepath.Join(dataDir, "geoip.dat")
	g, err := build(dat)
	if err != nil {
		return nil
	}
	instance = g
	return instance
}

// Country returns the two-letter country code for an IPv4 address string, or "".
func (g *GeoIP) Country(ipStr string) string {
	ip := ParseIPv4(ipStr)
	if ip == 0 && ipStr != "0.0.0.0" {
		return ""
	}
	k := int32(ip) ^ math.MinInt32
	idx := find(g.ranges, k)
	if idx >= 0 {
		return g.codeNames[g.ranges[idx].code]
	}
	return ""
}

// IsCDN returns true if the IPv4 address belongs to a CDN range.
func (g *GeoIP) IsCDN(ipStr string) bool {
	ip := ParseIPv4(ipStr)
	if ip == 0 && ipStr != "0.0.0.0" {
		return false
	}
	k := int32(ip) ^ math.MinInt32
	return find(g.cdnRanges, k) >= 0
}

// CountryForHost resolves a hostname to IPv4 and looks it up.
func (g *GeoIP) CountryForHost(host string) string {
	// If already an IP
	if c := g.Country(host); c != "" {
		return c
	}
	// DNS resolve
	ips, err := net.LookupIP(host)
	if err != nil {
		return ""
	}
	for _, ip := range ips {
		if v4 := ip.To4(); v4 != nil {
			ipStr := v4.String()
			if g.IsCDN(ipStr) {
				return "CDN"
			}
			if c := g.Country(ipStr); c != "" {
				return c
			}
		}
	}
	return ""
}

// ParseIPv4 parses a dotted IPv4 string into a uint32.
func ParseIPv4(s string) uint32 {
	parts := strings.Split(s, ".")
	if len(parts) != 4 {
		return 0
	}
	var v uint32
	for _, p := range parts {
		n, err := strconv.Atoi(p)
		if err != nil || n < 0 || n > 255 {
			return 0
		}
		v = (v << 8) | uint32(n)
	}
	return v
}

func find(ranges []range32, k int32) int {
	lo, hi := 0, len(ranges)-1
	best := -1
	for lo <= hi {
		mid := (lo + hi) / 2
		if ranges[mid].start <= k {
			best = mid
			lo = mid + 1
		} else {
			hi = mid - 1
		}
	}
	if best >= 0 && ranges[best].end >= k {
		return best
	}
	return -1
}

// protobuf reader for parsing geoip.dat
type pbReader struct {
	b   []byte
	pos int
	end int
}

func (r *pbReader) varint() uint64 {
	var v uint64
	var shift uint
	for r.pos < r.end && r.pos < len(r.b) {
		c := r.b[r.pos]
		r.pos++
		v |= uint64(c&0x7F) << shift
		if c < 0x80 {
			return v
		}
		shift += 7
	}
	return v
}

func (r *pbReader) more() bool { return r.pos < r.end }

func (r *pbReader) skip(wire int) {
	switch wire {
	case 0:
		r.varint()
	case 1:
		r.pos += 8
	case 2:
		l := int(r.varint())
		r.pos += l
	case 5:
		r.pos += 4
	}
}

func build(datFile string) (result *GeoIP, retErr error) {
	defer func() {
		if r := recover(); r != nil {
			result = nil
			retErr = fmt.Errorf("geoip.dat parse panic: %v", r)
		}
	}()
	data, err := os.ReadFile(datFile)
	if err != nil {
		return nil, fmt.Errorf("read geoip.dat: %w", err)
	}

	type ipRange struct {
		start uint32
		end   uint32
		code  int16
	}

	var ranges []ipRange
	var cdnRanges []ipRange
	var codeNames []string

	top := &pbReader{b: data, pos: 0, end: len(data)}
	for top.more() {
		key := top.varint()
		if key&7 != 2 {
			top.skip(int(key & 7))
			continue
		}
		entryLen := int(top.varint())
		entryEnd := top.pos + entryLen
		if entryEnd > len(data) {
			break
		}
		e := &pbReader{b: data, pos: top.pos, end: entryEnd}

		var code string
		var cidrs []ipRange

		for e.more() {
			k := e.varint()
			field := k >> 3
			wire := k & 7
			if wire == 2 {
				l := int(e.varint())
				if e.pos+l > len(data) {
					break
				}
				if field == 1 {
					code = strings.ToUpper(string(data[e.pos : e.pos+l]))
				} else if field == 2 {
					if r := parseCIDR(data, e.pos, e.pos+l); r != nil {
						cidrs = append(cidrs, ipRange{start: r[0], end: r[1]})
					}
				}
				e.pos += l
			} else {
				e.skip(int(wire))
			}
		}
		top.pos = entryEnd

		if code == "" {
			continue
		}
		if cdnTags[code] {
			for _, r := range cidrs {
				cdnRanges = append(cdnRanges, ipRange{start: r.start, end: r.end})
			}
		} else if len(code) == 2 {
			idx := int16(len(codeNames))
			codeNames = append(codeNames, code)
			for _, r := range cidrs {
				r.code = idx
				ranges = append(ranges, r)
			}
		}
	}

	sort.Slice(ranges, func(i, j int) bool { return ranges[i].start < ranges[j].start })
	sort.Slice(cdnRanges, func(i, j int) bool { return cdnRanges[i].start < cdnRanges[j].start })

	result := &GeoIP{
		codeNames: codeNames,
		ranges:    make([]range32, len(ranges)),
		cdnRanges: make([]range32, len(cdnRanges)),
	}
	for i, r := range ranges {
		result.ranges[i] = range32{
			start: int32(r.start) ^ math.MinInt32,
			end:   int32(r.end) ^ math.MinInt32,
			code:  r.code,
		}
	}
	for i, r := range cdnRanges {
		result.cdnRanges[i] = range32{
			start: int32(r.start) ^ math.MinInt32,
			end:   int32(r.end) ^ math.MinInt32,
		}
	}
	return result, nil
}

func parseCIDR(b []byte, from, to int) []uint32 {
	r := &pbReader{b: b, pos: from, end: to}
	var ip uint32
	hasIP := false
	prefix := 32

	for r.more() {
		k := r.varint()
		field := k >> 3
		wire := k & 7
		switch {
		case field == 1 && wire == 2:
			l := int(r.varint())
			if l == 4 && r.pos+4 <= len(b) {
				ip = binary.BigEndian.Uint32(b[r.pos : r.pos+4])
				hasIP = true
			}
			r.pos += l
		case field == 2 && wire == 0:
			prefix = int(r.varint())
		default:
			r.skip(int(wire))
		}
	}

	if !hasIP || prefix < 0 || prefix > 32 {
		return nil
	}
	size := uint32(1) << (32 - prefix)
	start := ip & ^(size - 1)
	return []uint32{start, start + size - 1}
}
