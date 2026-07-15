# Redis + Spring MVC + React showcase

This example runs two Spring Boot instances against one Redis server. A mutation through either
instance publishes a `todos` invalidation with the Redis bridge, both instances receive it, and the
browser refetches through whichever backend is selected in the page.

## Run it

Requirements: Java 21, Docker Compose, Node.js, and Corepack.

```bash
./examples/redis/run-demo.sh
```

Open <http://localhost:5173>. Use the **Backend server** selector to switch the page's HTTP and SSE
connections between server 1 (`8080`) and server 2 (`8081`). Add or toggle a todo and watch:

- the **Browser activity** panel (and browser console) show the SSE invalidation and HTTP refetch;
- both backend processes log the same invalidation ID; and
- the selected backend log the mutation and subsequent HTTP query.

The script starts Redis from `compose.yml`, builds the local Java modules, starts both application
instances and the Vite frontend, then cleans everything up when you press Ctrl-C. Redis also stores
the example todos so both app instances return the same source data.
