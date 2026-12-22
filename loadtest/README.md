# Load test

Simulates browser tabs against two application nodes that share Redis behind nginx. Each tab follows
the same rules as the JavaScript client: it fetches, subscribes, refetches when invalidated, opens a
new stream before closing the old one, and presents its token as fresh after losing a stream.

Every write increases a version number, so the test does not only measure: it **fails** if a tab was
not told about, or did not fetch, the latest write of every tag it reads.

```bash
./loadtest/run-local.sh --tabs=1600 --tags=500 --cap=1000            # Docker
./loadtest/run-k8s.sh <kube-context> --tabs=1600 --tags=500 --cap=1000
```

`run-k8s.sh` uses a temporary namespace, copies the jar into the pods (no registry needed), and
deletes the namespace afterwards. A small version runs as a normal test in the `with-examples` build.

| Phase | What happens | What must hold |
| --- | --- | --- |
| open | Every tab fetches and subscribes at once | All become live |
| cap | Every node is filled with extra streams | Exactly `--cap` fit, the next gets `503`, and all are released |
| steady | Writes at a fixed rate | No stale tab; p99 at most `--max-p99-ms`, if given |
| fan-out | Five writes to a tag every tab reads | No stale tab |
| moving | Streams are replaced while writing | No stale tab |
| reconnect | Every stream drops at once while writing | Everyone returns and is caught up |
| close | Every tab goes away | Nodes release every stream; heap after a collection is printed |

`NODE_HEAP` (default `384m`) sets the maximum heap of each node.

Options, with defaults: `--tabs=500`, `--tags=200`, `--writes=20` (per second), `--steady=60`
(seconds), `--moves=20` (per second), `--cap=0` (off), `--cleanup=30` (seconds), `--max-p99-ms=0`
(off), `--out=<file>`. The client runs on the same machine as the nodes, so compare results only with
runs on the same hardware.

## Results

2026-12-22, on one 4-vCPU Talos node that also ran other workloads. Limits: 1 CPU per application node,
0.5 for nginx, 0.25 for Redis, 1.5 for the client. 20 writes/s, Java 21, commit `11ea38c`.

| | 1,600 tabs, limit 1,000 per node | 5,000 tabs, limit 3,000 per node |
| --- | --- | --- |
| Heap (`NODE_HEAP`) | 384 MB | 768 MB |
| Steady, write to invalidation, p50 / p95 / p99 | 28.6 / 34.5 / 38.7 ms (5 minutes) | 28.8 / 40.9 / 156.2 ms (1 minute, 384 MB heap) |
| Fan-out to every tab, p99 | 242 ms | 1,169 ms (384 MB heap) |
| Every stream dropped: all live again within | 7.8 s | 14.3 s |
| Heap after a collection, node at its limit | 137 MB | 351 MB |
| CPU per node, steady | 0.15 cores | 0.31 cores |
| Stale tabs | 0 | 0 |

The 25 ms coalescing window accounts for most of the p50. With 5,000 tabs and a 384 MB heap, both
nodes ran out of memory when every stream dropped at once; the other phases passed.
