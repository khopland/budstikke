# Redis + Spring MVC + React showcase

This example runs two Spring Boot instances against one Redis server. They share a token secret, so
either instance accepts tokens the other signed. A mutation through either instance invalidates the
`todos` tag, Redis gives it to both instances, and every tab refetches through its own backend.

## Run it

Requirements: Java 21, Docker Compose, Node.js, and Corepack.

```bash
./examples/redis/run-demo.sh
```

Open <http://localhost:5173> in two tabs and use the **Backend server** selector to point them at
server 1 (`8080`) and server 2 (`8081`). Add or toggle a todo in one tab and watch:

- the **Browser activity** panel in the other tab show the invalidation and the HTTP refetch;
- both backend processes log the same invalidated tags; and
- the selected backend log the mutation and subsequent HTTP query.

The script starts Redis from `compose.yml`, builds the local Java modules, starts both application
instances and the Vite frontend, then cleans everything up when you press Ctrl-C. Redis also stores
the example todos so both app instances return the same source data.
