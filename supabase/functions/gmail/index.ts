import { handle } from "./gmail.mjs"

Deno.serve((request) => handle(request, Deno.env.toObject()))
