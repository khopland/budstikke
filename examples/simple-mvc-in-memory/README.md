# Simple Spring MVC in-memory example

This is the smallest complete example. One Spring Boot process keeps the todos and the live
invalidations in memory; no Redis or Docker is needed.

## Run it

Requirements: Java 21, Node.js, and Corepack.

Terminal one, from the repository root:

```bash
./mvnw -f java/pom.xml install -DskipTests
./mvnw -f examples/simple-mvc-in-memory/backend/pom.xml spring-boot:run
```

Terminal two:

```bash
cd examples/simple-mvc-in-memory/frontend
corepack pnpm install --frozen-lockfile
corepack pnpm dev
```

Open <http://localhost:5173> in two tabs. `GET /api/todos` reports that it read the `todos` tag;
adding or toggling a todo invalidates it, and both tabs refetch. The frontend never names the tag.
