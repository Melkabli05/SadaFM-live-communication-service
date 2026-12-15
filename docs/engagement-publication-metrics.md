# Engagement publication baseline

The live communication service keeps applying and acknowledging pending progress before handing room updates to `RoomEvents`. The counters and timers have no request-derived labels.

| Meter | What it measures |
|---|---|
| `engagement.progress.persistence` | Latency of applying a nonempty pending progress batch and acknowledging it; attempts include failures. |
| `engagement.progress.persistence.failures` | Failed persistence or acknowledgement attempts. |
| `engagement.update.handoff` | Duration of the publisher call to `RoomEvents`, including failures. |
| `engagement.update.handoff.failures` | Failed calls to `RoomEvents`. |
| `engagement.update.operation.to.handoff` | Successful handoffs, measured from the server timestamp used by the Redis operation. This includes Redis work, not only time after mutation. |

Poll updates can be coalesced by `RoomEvents` after handoff. None of these instruments measures client delivery. Compare timer counts and durations across equivalent traffic, and use client-side tracing separately before attributing an end-to-end delay to persistence. No histogram buckets were enabled by this change.

## Why progress remains synchronous

Pending progress is written atomically with activity updates and retained for 24 hours; application uses an event-ID deduplication set, retained for one year, and acknowledgement follows successful application. Later eligible updates can retry outstanding events, and room closure attempts a drain. We found no independent restart drain or bounded worker for pending progress. Do not remove the synchronous attempt until a recovery path is tested against crashes, deduplicated replay, room closure, and expiration.
