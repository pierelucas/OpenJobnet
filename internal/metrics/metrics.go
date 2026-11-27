package metrics

import (
	"bufio"
	"fmt"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"
)

type Host struct {
	CPUPercent     float64 `json:"cpu_percent"`
	MemUsedBytes   uint64  `json:"mem_used_bytes"`
	MemTotalBytes  uint64  `json:"mem_total_bytes"`
	DiskUsedBytes  uint64  `json:"disk_used_bytes"`
	DiskTotalBytes uint64  `json:"disk_total_bytes"`
}

type Process struct {
	RSSBytes uint64 `json:"rss_bytes"`
	Running  bool   `json:"running"`
}

type Snapshot struct {
	Host    Host    `json:"host"`
	Gateway Process `json:"gateway"`
	Worker  Process `json:"worker"`
}

type Sampler struct {
	DataDir    string
	GatewayPID int
	WorkerPID  func() int

	mu      sync.Mutex
	lastAt  time.Time
	lastCPU cpuTimes
}

type cpuTimes struct {
	idle, total uint64
}

func (s *Sampler) Snapshot() Snapshot {
	s.mu.Lock()
	defer s.mu.Unlock()

	var out Snapshot
	out.Host.MemTotalBytes, out.Host.MemUsedBytes = memory()
	out.Host.DiskTotalBytes, out.Host.DiskUsedBytes = disk(s.DataDir)
	out.Gateway.RSSBytes = rss(s.GatewayPID)
	out.Gateway.Running = true
	if s.WorkerPID != nil {
		pid := s.WorkerPID()
		out.Worker.Running = pid > 0
		out.Worker.RSSBytes = rss(pid)
	}

	now := time.Now()
	cpu := readCPU()
	if !s.lastAt.IsZero() {
		dTotal := float64(cpu.total - s.lastCPU.total)
		dIdle := float64(cpu.idle - s.lastCPU.idle)
		if dTotal > 0 {
			out.Host.CPUPercent = 100 * (1 - dIdle/dTotal)
			if out.Host.CPUPercent < 0 {
				out.Host.CPUPercent = 0
			}
		}
	}
	s.lastAt = now
	s.lastCPU = cpu
	return out
}

func readCPU() cpuTimes {
	f, err := os.Open("/proc/stat")
	if err != nil {
		return cpuTimes{}
	}
	defer f.Close()
	sc := bufio.NewScanner(f)
	if !sc.Scan() {
		return cpuTimes{}
	}
	fields := strings.Fields(sc.Text())
	if len(fields) < 5 || fields[0] != "cpu" {
		return cpuTimes{}
	}
	var vals []uint64
	for _, v := range fields[1:] {
		n, _ := strconv.ParseUint(v, 10, 64)
		vals = append(vals, n)
	}
	var total uint64
	for _, v := range vals {
		total += v
	}
	idle := vals[3]
	if len(vals) > 4 {
		idle += vals[4]
	}
	return cpuTimes{idle: idle, total: total}
}

func memory() (total, used uint64) {
	f, err := os.Open("/proc/meminfo")
	if err != nil {
		return 0, 0
	}
	defer f.Close()
	var avail uint64
	sc := bufio.NewScanner(f)
	for sc.Scan() {
		line := sc.Text()
		switch {
		case strings.HasPrefix(line, "MemTotal:"):
			total = parseKB(line)
		case strings.HasPrefix(line, "MemAvailable:"):
			avail = parseKB(line)
		}
	}
	if total >= avail {
		used = total - avail
	}
	return total, used
}

func parseKB(line string) uint64 {
	fields := strings.Fields(line)
	if len(fields) < 2 {
		return 0
	}
	n, _ := strconv.ParseUint(fields[1], 10, 64)
	return n * 1024
}

func disk(path string) (total, used uint64) {
	var st syscall.Statfs_t
	if err := syscall.Statfs(path, &st); err != nil {
		return 0, 0
	}
	total = st.Blocks * uint64(st.Bsize)
	free := st.Bavail * uint64(st.Bsize)
	if total >= free {
		used = total - free
	}
	return total, used
}

func rss(pid int) uint64 {
	if pid <= 0 {
		return 0
	}
	b, err := os.ReadFile(fmt.Sprintf("/proc/%d/status", pid))
	if err != nil {
		return 0
	}
	for _, line := range strings.Split(string(b), "\n") {
		if strings.HasPrefix(line, "VmRSS:") {
			return parseKB(line)
		}
	}
	return 0
}

func (s Snapshot) String() string {
	return fmt.Sprintf("cpu=%.1f mem=%d/%d disk=%d/%d", s.Host.CPUPercent,
		s.Host.MemUsedBytes, s.Host.MemTotalBytes, s.Host.DiskUsedBytes, s.Host.DiskTotalBytes)
}

func DirSize(path string) (int64, error) {
	var total int64
	err := filepath.Walk(path, func(_ string, info os.FileInfo, err error) error {
		if err != nil {
			return nil
		}
		if !info.IsDir() {
			total += info.Size()
		}
		return nil
	})
	return total, err
}
