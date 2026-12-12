import { canonical, intent, rows } from "./intents.mjs";
import { normalize } from "./identity.mjs";
import { requireThat } from "./wire.mjs";

/** Retain only conflicts from this browser's own submission. Other rows in the batch are final. */
export function collectVariants(queue, { list, results }) {
  const ordinary = [];
  for (const result of results) {
    const conflict = list.projection.conflicts?.[result.id];
    if (result.outcome !== "conflict" || conflict?.code !== "variant") {
      ordinary.push(result);
      continue;
    }
    const key = list.id + "/" + result.id;
    if (!queue.has(key)) queue.set(key, { key, listId: list.id, id: result.id, conflict, name: conflict.incoming.name });
  }
  return { list, results: ordinary };
}

/** A retry after a lost reply must reuse both identities. A competing addition must never be incremented. */
export async function saveVariant(api, list, entry, now) {
  requireThat(list && list.id === entry.listId && !list.archived, "not_found");
  const p = list.projection, incoming = entry.conflict.incoming;
  const source = p.conflicts?.[entry.id];
  requireThat(source?.code === "variant" && source.incoming.proposedId === incoming.proposedId, "captureExpired");
  if (!entry.pending) {
    const name = entry.name.trim(), key = canonical(normalize(name), p.aliases);
    requireThat(key && name.length <= 1000, "invalidName");
    requireThat(key !== canonical(incoming.key, p.aliases) &&
      !rows(p).some(row => canonical(row.facts.key, p.aliases) === key), "conflict_identity");
    entry.pending = intent(list.id, "reuse", { ...incoming, name, key,
      proposedId: crypto.randomUUID(), createdAt: now, updatedAt: now });
  }
  const sent = entry.pending;
  const reply = await api.send(list.id, [sent]);
  const result = reply.results.find(row => row.id === sent.id);
  requireThat(result, "captureUncertain");
  entry.pending = null;
  if (result.outcome === "applied") return;
  if (result.outcome === "no_op") {
    // A replay of our successful operation has the proposed row. A collision never creates it.
    requireThat(Object.hasOwn(reply.list.projection.rows, sent.payload.proposedId), "conflict_identity");
    return;
  }
  requireThat(false, result.outcome === "upgrade_required" ? "upgrade_required" : "rejected");
}
