import { handle } from "./notify.mjs"

Deno.serve((request) => handle(request, Deno.env.toObject()))
