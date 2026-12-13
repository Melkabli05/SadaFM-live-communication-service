// SSE hallway feed held connections, small VU. Auth required (see room-join note).
// Each VU holds one stream HOLD_SECONDS; k6 buffers body, so this measures
// connect + first SNAPSHOT + hold stability, not per-event latency.
//   k6 run -e BASE_URL=http://localhost:8080 -e AUTH_TOKEN=... k6/sse-feed.js
import http from 'k6/http';
import { check } from 'k6';
const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const HOLD = __ENV.HOLD_SECONDS || '25'; // >20s ping interval
export function setup() { if (!__ENV.AUTH_TOKEN) throw new Error('AUTH_TOKEN required (test account only)'); }
export const options = {
  scenarios: { sse: { executor:'constant-vus', vus:5, duration:'2m' } },
  thresholds: {
    'http_req_duration{name:sse-feed}': ['p(95)<35000'],
    checks: ['rate>0.95'],
  },
};
export default function () {
  const headers = { Authorization:`Bearer ${__ENV.AUTH_TOKEN}`, Accept:'text/event-stream' };
  if (__ENV.DPOP_PROOF) { headers.Authorization=`DPoP ${__ENV.AUTH_TOKEN}`; headers.DPoP=__ENV.DPOP_PROOF; }
  const r = http.get(`${BASE}/api/v1/voice-rooms/feed`,
    { headers, tags:{name:'sse-feed'}, timeout:`${HOLD}s`, responseType:'text' });
  // Timeout after holding is expected; success = SNAPSHOT received before it.
  check(r, { 'snapshot received': x=>(x.body||'').includes('SNAPSHOT') });
}
