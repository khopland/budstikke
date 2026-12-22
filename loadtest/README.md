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

Options, with defaults: `--tabs=500`, `--tags=200`, `--writes=20` (per second), `--steady=60`
(seconds), `--moves=20` (per second), `--cap=0` (off), `--cleanup=30` (seconds), `--max-p99-ms=0`
(off), `--out=<file>`. The client runs on the same machine as the nodes, so compare results only with
runs on the same hardware.
