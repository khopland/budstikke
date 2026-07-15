import { useCallback, useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import { QueryClient, QueryClientProvider, useMutation, useQuery } from "@tanstack/react-query";
import { SseQueryBridgeClient } from "@khopland/sse-query-bridge";
import { createTanStackBridge, type TanStackBridge } from "@khopland/sse-query-bridge-tanstack";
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
  const [events] = useState(() => new SseQueryBridgeClient({
    url: `${server.baseUrl}/sse-query-bridge/events`,
    onError: (error) => console.error(`[${server.id}] SSE error`, error),
  }));
  const [bridge] = useState<TanStackBridge>(() => createTanStackBridge(events, queryClient));
  const [connection, setConnection] = useState(events.state);
  const [activity, setActivity] = useState<string[]>([]);
  const log = useCallback((message: string) => {
    console.info(`[${server.id}] ${message}`);
    setActivity((current) => [`${new Date().toLocaleTimeString()} · ${message}`, ...current].slice(0, 6));
  }, [server.id]);

  useEffect(() => {
    const unsubscribeState = events.subscribeState((state) => {
      setConnection(state);
      log(`SSE connection is ${state}`);
    });
    const unsubscribeEvents = events.subscribeEvents((event) =>
      log(`received invalidation ${event.id} for '${event.topic}'`));
    return () => {
      unsubscribeState();
      unsubscribeEvents();
    };
  }, [events, log]);

  return <QueryClientProvider client={queryClient}>
    <TodoPage
      server={server}
      bridge={bridge}
      connection={connection}
      activity={activity}
      log={log}
      onServerChange={onServerChange}
    />
  </QueryClientProvider>;
}

function TodoPage({ server, bridge, connection, activity, log, onServerChange }: {
  server: Server;
  bridge: TanStackBridge;
  connection: string;
  activity: string[];
  log: (message: string) => void;
  onServerChange: (id: string) => void;
}) {
  const [title, setTitle] = useState("");
  useEffect(() => {
    const registration = bridge.register({ topic: "todos", queryKey: ["todos"] });
    log("subscribed to the 'todos' topic");
    return () => registration.dispose();
  }, [bridge, log]);

  const todos = useQuery({
    queryKey: ["todos"],
    queryFn: async (): Promise<Todo[]> => {
      const response = await fetch(`${server.baseUrl}/api/todos`);
      if (!response.ok) throw new Error("Could not load todos");
      log("refetched todos over HTTP");
      return response.json() as Promise<Todo[]>;
    },
  });

  const add = useMutation({
    mutationFn: async (newTitle: string) => {
      const response = await fetch(`${server.baseUrl}/api/todos`, {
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
      const response = await fetch(`${server.baseUrl}/api/todos/${id}/toggle`, { method: "POST" });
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
    <p className="intro">Choose either backend, then mutate a todo. Redis sends the invalidation
      to both app instances and this page refetches through the selected server.</p>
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
        : <p>Waiting for the SSE connection…</p>}
    </section>
  </main>;
}

createRoot(document.getElementById("root")!).render(<App />);
