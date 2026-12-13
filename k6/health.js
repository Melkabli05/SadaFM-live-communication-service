// Small-VU smoke: both /health. Safe default for prod free tier.
// k6 run k6/health.js   (override USER_URL/LIVE_URL via -e)
import http from 'k6/http';
import { check, sleep } from 'k6';
const USER = __ENV.USER_URL || 'https://sadafm-user-service.onrender.com';
const LIVE = __ENV.LIVE_URL || 'https://live-communication-service.onrender.com';
export const options = {
  scenarios: { health: { executor: 'ramping-vus', startVUs: 0,
    stages: [{duration:'30s',target:3},{duration:'1m',target:3},{duration:'15s',target:0}] } },
  thresholds: {
    http_req_failed: [{threshold:'rate<0.01', abortOnFail:true, delayAbortEval:'20s'}],
    'http_req_duration{name:user-health}': ['p(95)<2000'], // Render cold start headroom
    'http_req_duration{name:live-health}': ['p(95)<2000'],
    checks: ['rate>0.99'],
  },
};
export default function () {
  for (const [name, base] of [['user-health',USER],['live-health',LIVE]]) {
    const r = http.get(`${base}/health`, {tags:{name}, timeout:'30s'});
    check(r, {[`${name} 200`]: x=>x.status===200, [`${name} UP`]: x=>(x.body||'').includes('UP')});
  }
  sleep(2);
}
