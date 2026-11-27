package metrics

import "testing"

func TestSnapshotHasHostValues(t *testing.T) {
	s := &Sampler{DataDir: t.TempDir(), GatewayPID: 1}
	first := s.Snapshot()
	if first.Host.MemTotalBytes == 0 {
		t.Fatal("mem total is zero")
	}
	if first.Host.DiskTotalBytes == 0 {
		t.Fatal("disk total is zero")
	}
	second := s.Snapshot()
	if second.Host.CPUPercent < 0 || second.Host.CPUPercent > 100 {
		t.Fatalf("cpu = %f", second.Host.CPUPercent)
	}
}
