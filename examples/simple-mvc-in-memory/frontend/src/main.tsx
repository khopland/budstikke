import { StrictMode, useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import { QueryClient, QueryClientProvider, useMutation, useQuery } from "@tanstack/react-query";
import { SseQueryBridgeClient } from "@khopland/sse-query-bridge";
import { createTanStackBridge } from "@khopland/sse-query-bridge-tanstack";
import "./styles.css";

type Todo = { id: number; title: string; completed: boolean };

const queryClient = new QueryClient();
const events = new SseQueryBridgeClient();
const bridge = createTanStackBridge(events, queryClient);

function TodoPage() {
  const [title, setTitle] = useState("");
  const [connectionState, setConnectionState] = useState(events.state);
  useEffect(() => events.subscribeState(setConnectionState), []);
  useEffect(() => {
    const registration = bridge.register({ topic: "todos", queryKey: ["todos"] });
    return () => registration.dispose();
  }, []);

  const todos = useQuery({
    queryKey: ["todos"],
    queryFn: async (): Promise<Todo[]> => {
      const response = await fetch("/api/todos");
      if (!response.ok) throw new Error("Could not load todos");
      return response.json() as Promise<Todo[]>;
    },
  });

  const add = useMutation({
    mutationFn: async (newTitle: string) => {
      const response = await fetch("/api/todos", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ title: newTitle }),
      });
      if (!response.ok) throw new Error("Could not add todo");
    },
    onSuccess: () => setTitle(""),
  });

  const toggle = useMutation({
    mutationFn: async (id: number) => {
      const response = await fetch(`/api/todos/${id}/toggle`, { method: "POST" });
      if (!response.ok) throw new Error("Could not toggle todo");
    },
  });

  return <main>
    <p className="eyebrow">Spring Boot · MVC · React</p>
    <h1>SSE Query Bridge</h1>
    <p className="intro">Open this page in two tabs. A mutation in either tab publishes a
      <code>todos</code> invalidation, and both TanStack Query caches refetch automatically.</p>
    <p aria-live="polite">Live updates: {connectionState}</p>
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
  </main>;
}

createRoot(document.getElementById("root")!).render(
  <StrictMode><QueryClientProvider client={queryClient}><TodoPage /></QueryClientProvider></StrictMode>,
);
