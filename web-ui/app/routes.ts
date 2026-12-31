import { type RouteConfig, index, route } from "@react-router/dev/routes";

export default [index("routes/home.tsx"), route("chat", "routes/conversations.tsx"), route("c/:id", "routes/c.$id.tsx")] satisfies RouteConfig;
