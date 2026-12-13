// Room-join latency, small VU. AUTH REQUIRED + strict DPoP in prod:
// supply a short-lived test account token and a fresh DPoP proof per run is
// NOT reusable (jti/iat/htu) — run against staging/local with DPoP relaxed,
// or extend with per-request proof signing. Never use a real user token.
//   k6 run -e BASE_URL=http://localhost:8080 -e ROOM_ID=... -e AUTH_TOKEN=... k6/room-join.js
import http from 'k6/http';
import { check, sleep } from 'k6';
const BASE = __ENV.BASE_URL || 'http://localhost:8080';
export function setup() {
  if (!__ENV.ROOM_ID || !__ENV.AUTH_TOKEN) throw new Error('ROOM_ID and AUTH_TOKEN required (test account only)');
}
export const options = {
  scenarios: { join: { executor:'ramping-vus', startVUs:0,
    stages:[{duration:'30s',target:5},{duration:'1m',target:5},{duration:'15s',target:0}] } },
  thresholds: {
    http_req_failed: [{threshold:'rate<0.05', abortOnFail:true, delayAbortEval:'20s'}],
    'http_req_duration{name:room-join}': ['p(95)<1000','p(99)<2000'],
    checks: ['rate>0.95'],
  },
};
export default function () {
  const headers = { Authorization: `Bearer ${__ENV.AUTH_TOKEN}`, 'Content-Type':'application/json' };
  if (__ENV.DPOP_PROOF) { headers.Authorization = `DPoP ${__ENV.AUTH_TOKEN}`; headers.DPoP = __ENV.DPOP_PROOF; }
  const r = http.post(`${BASE}/api/v1/voice-rooms/${__ENV.ROOM_ID}/participants/join`, null,
    { headers, tags:{name:'room-join'}, timeout:'15s' });
  check(r, { 'join 200': x=>x.status===200, 'has session': x=>(x.body||'').length>2 });
  sleep(3); // presence/rate-limit friendly; joins are idempotent-ish listener joins
}
