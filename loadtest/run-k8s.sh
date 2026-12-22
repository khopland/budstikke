#!/bin/sh
# Runs the load test in a temporary namespace of a Kubernetes cluster and deletes it afterwards.
# Usage: run-k8s.sh <kube-context> [client options]
set -eu
context=${1:?usage: run-k8s.sh <kube-context> [client options]}
shift
cap=1000
for option in "$@"; do case $option in --cap=*) cap=${option#--cap=} ;; esac; done
[ "$cap" -gt 0 ] || cap=1000
cd "$(dirname -- "$0")"
../mvnw -q --batch-mode --no-transfer-progress -f ../java/pom.xml install -Pwith-examples -DskipTests
jar=$(ls target/budstikke-loadtest-*-app.jar)
namespace=budstikke-loadtest
k() { kubectl --context "$context" -n "$namespace" "$@"; }
copy() { k exec -i "$1" -- sh -c "cat > /app/$2.part && mv /app/$2.part /app/$2"; }

# Fails when the namespace exists: another run may be using it.
kubectl --context "$context" create namespace "$namespace"
trap 'kubectl --context "$context" delete namespace "$namespace" --wait=false' EXIT
trap 'exit 130' INT TERM
k create configmap nginx --from-file=deploy/nginx.conf
sed "s/__CAP__/$cap/; s/__HEAP__/${NODE_HEAP:-384m}/" deploy/k8s.yaml | k apply -f -
k wait pod/node-1 pod/node-2 pod/client --for=jsonpath='{.status.phase}'=Running --timeout=5m
k wait pod/redis --for=condition=Ready --timeout=2m
copy node-1 app.jar < "$jar"
copy node-2 app.jar < "$jar"
k wait pod/node-1 pod/node-2 pod/proxy --for=condition=Ready --timeout=3m
printf '%s' "$*" | copy client args
copy client app.jar < "$jar"
k logs -f client
k wait pod/client --for=jsonpath='{.status.containerStatuses[0].state.terminated}' --timeout=10m >/dev/null
code=$(k get pod client -o jsonpath='{.status.containerStatuses[0].state.terminated.exitCode}')
if [ "$code" != 0 ]; then
  k get pods
  for pod in node-1 node-2 proxy; do echo "--- $pod"; k logs "$pod" --tail=20; done
fi
exit "$code"
