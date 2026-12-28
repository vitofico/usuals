import { captures, intent } from "./intents.mjs";

/** Confirmed batches leave the retry set. An uncertain reply retains its exact operation IDs. */
export function importSender({ lists, listId, projection, occasionPacks = false, now = Date.now }) {
  const pending = new Map();
  return async (items, progress = () => {}) => {
    const keys = items.map(item => JSON.stringify(item)), payloads = captures(projection(), items, now());
    const operations = items.map((item, index) => {
      if (!pending.has(keys[index])) pending.set(keys[index], intent(listId, occasionPacks ? "pack" : "reuse", payloads[index]));
      return pending.get(keys[index]);
    });
    const indexes = new Map(operations.map((operation, index) => [operation.id, index]));
    const completed = [];
    return lists.send(listId, operations, { onBatch: results => {
      for (const result of results) {
        const index = indexes.get(result.id);
        if (index === undefined) continue;
        pending.delete(keys[index]);
        completed.push({ index, ...result });
      }
      progress(completed);
    } });
  };
}
