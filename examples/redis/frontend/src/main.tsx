import { useCallback, useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import { QueryClient, QueryClientProvider, useMutation, useQuery } from "@tanstack/react-query";
import { createLive } from "@khopland/sse-query-bridge";
import { createLiveQueries, type LiveQueries } from "@khopland/sse-query-bridge-tanstack";
import "./styles.css";

type Todo = { id: number; title: string; completed: boolean };
type Server = { id: string; label: string; baseUrl: string };

const servers: Server[] = [
  { id: "server-1", label: "Server 1 · port 8080", baseUrl: "/server-1" },
  { id: "server-2", label: "Server 2 · port 8081", baseUrl: "/server-2" },
];

function App() {
  const [serverId, setServerId] = useState(servers[0].id);
  const server = servers.find(({ id }) => id === serverId) ?? servers[0];

  return <ServerPage key={server.id} server={server} onServerChange={setServerId} />;
}

function ServerPage({ server, onServerChange }: {
  server: Server;
  onServerChange: (id: string) => void;
}) {
  const [queryClient] = useState(() => new QueryClient());
  const [live] = useState(() => createLive({
    url: `${server.baseUrl}/sse-query-bridge/live`,
    onError: (error) => console.warn(`[${server.id}] live updates`, error),
  }));
  const [liveQueries] = useState(() => createLiveQueries(live, queryClient));
  const [connection, setConnection] = useState(live.state);
  const [activity, setActivity] = useState<string[]>([]);
  const log = useCallback((message: string) => {
    console.info(`[${server.id}] ${message}`);
    setActivity((current) => [`${new Date().toLocaleTimeString()} · ${message}`, ...current].slice(0, 6));
  }, [server.id]);

  useEffect(() => {
    const unsubscribeState = live.onStateChange((state) => {
      setConnection(state);
      log(`live stream is ${state}`);
    });
    const unsubscribeInvalidations = live.onInvalidate((tags) => log(`invalidated ${tags.map((tag) => `'${tag}'`).join(", ")}`));
    return () => {
      unsubscribeState();
      unsubscribeInvalidations();
    };
  }, [live, log]);
  useEffect(() => () => {
    liveQueries.dispose();
    live.close();
  }, [live, liveQueries]);

  return <QueryClientProvider client={queryClient}>
    <TodoPage
      server={server}
      liveQueries={liveQueries}
      connection={connection}
      activity={activity}
      log={log}
      onServerChange={onServerChange}
    />
  </QueryClientProvider>;
}

function TodoPage({ server, liveQueries, connection, activity, log, onServerChange }: {
  server: Server;
  liveQueries: LiveQueries;
  connection: string;
  activity: string[];
  log: (message: string) => void;
  onServerChange: (id: string) => void;
}) {
  const [title, setTitle] = useState("");

  // The response's Live-Tags header says this query read 'todos'; the adapter subscribes to it.
  const todos = useQuery({
    queryKey: ["todos"],
    queryFn: liveQueries.queryFn<Todo[]>(async ({ signal }) => {
      const response = await fetch(`${server.baseUrl}/api/todos`, { signal });
      log(`refetched todos over HTTP (reads ${response.headers.get("Live-Tags") ?? "nothing live"})`);
      return response;
    }),
  });

  const add = useMutation({
    mutationFn: async (newTitle: string) => {
      const response = await liveQueries.fetch(`${server.baseUrl}/api/todos`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ title: newTitle }),
      });
      if (!response.ok) throw new Error("Could not add todo");
      log("server accepted a new todo");
    },
    onSuccess: () => setTitle(""),
  });

  const toggle = useMutation({
    mutationFn: async (id: number) => {
      const response = await liveQueries.fetch(`${server.baseUrl}/api/todos/${id}/toggle`, { method: "POST" });
      if (!response.ok) throw new Error("Could not toggle todo");
      log(`server toggled todo ${id}`);
    },
  });

  return <main>
    <div className="server-bar">
      <label htmlFor="server">Backend server</label>
      <select id="server" value={server.id} onChange={(event) => onServerChange(event.target.value)}>
        {servers.map(({ id, label }) => <option key={id} value={id}>{label}</option>)}
      </select>
      <span className={`status ${connection}`}>{connection}</span>
    </div>
    <p className="eyebrow">Spring Boot · Redis · React</p>
    <h1>SSE Query Bridge</h1>
    <p className="intro">Open two tabs on different backends, then mutate a todo. Redis sends the
      invalidation to both app instances and each tab refetches through its own server.</p>
    <form onSubmit={(event) => { event.preventDefault(); if (title.trim()) add.mutate(title); }}>
      <input value={title} onChange={(event) => setTitle(event.target.value)} placeholder="Add a todo" />
      <button disabled={add.isPending}>Add</button>
    </form>
    {todos.isPending && <p>Loading…</p>}
    {todos.isError && <p className="error">{todos.error.message}</p>}
    <ul>{todos.data?.map((todo) => <li key={todo.id}>
      <label><input type="checkbox" checked={todo.completed}
        onChange={() => toggle.mutate(todo.id)} />
        <span className={todo.completed ? "done" : ""}>{todo.title}</span></label>
    </li>)}</ul>
    <section className="activity" aria-live="polite">
      <h2>Browser activity</h2>
      {activity.length ? activity.map((entry, index) => <p key={`${entry}-${index}`}>{entry}</p>)
        : <p>Waiting for the live stream…</p>}
    </section>
  </main>;
}

createRoot(document.getElementById("root")!).render(<App />);
