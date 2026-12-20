import { StrictMode, useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import { QueryClient, QueryClientProvider, useMutation, useQuery } from "@tanstack/react-query";
import { createLive } from "@khopland/sse-query-bridge";
import { createLiveQueries } from "@khopland/sse-query-bridge-tanstack";
import "./styles.css";

type Todo = { id: number; title: string; completed: boolean };

const queryClient = new QueryClient();
const live = createLive({ onError: (error) => console.warn("Live updates:", error) });
const liveQueries = createLiveQueries(live, queryClient);

function TodoPage() {
  const [title, setTitle] = useState("");
  const [liveState, setLiveState] = useState(live.state);
  useEffect(() => live.onStateChange(setLiveState), []);

  // The server says what this query read (the "todos" tag); no mapping on the client.
  const todos = useQuery(liveQueries.query<Todo[]>(["todos"], "/api/todos"));

  const add = useMutation({
    mutationFn: async (newTitle: string) => {
      const response = await liveQueries.fetch("/api/todos", {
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
      const response = await liveQueries.fetch(`/api/todos/${id}/toggle`, { method: "POST" });
      if (!response.ok) throw new Error("Could not toggle todo");
    },
  });

  return <main>
    <p className="eyebrow">Spring Boot · MVC · React</p>
    <h1>SSE Query Bridge</h1>
    <p className="intro">Open this page in two tabs. The todo list query reads the
      <code>todos</code> tag; a mutation in either tab invalidates it, and both tabs refetch.</p>
    <p aria-live="polite">Live updates: {liveState}</p>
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
