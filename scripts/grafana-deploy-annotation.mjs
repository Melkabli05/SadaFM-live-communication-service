#!/usr/bin/env node
// Create a Grafana deploy annotation (organization annotation, tagged).
// Docs: POST /api/annotations {time,tags,text} — dashboardUid/panelId optional.
// Usage:
//   GRAFANA_URL=https://vibrantivy361.grafana.net GRAFANA_TOKEN=glsa_... \
//   node scripts/grafana-deploy-annotation.mjs --service live-communication-service --sha $(git rev-parse --short HEAD)
// Token: Grafana service account with annotations:create. Never commit it.
import { execSync } from 'node:child_process';
const args = Object.fromEntries(process.argv.slice(2).join(' ').split('--').filter(Boolean)
  .map(s => { const [k, ...v] = s.trim().split(/\s+/); return [k, v.join(' ')]; }));
const url = (process.env.GRAFANA_URL || 'https://vibrantivy361.grafana.net').replace(/\/$/, '');
const token = process.env.GRAFANA_TOKEN;
if (!token) { console.error('GRAFANA_TOKEN required'); process.exit(2); }
const service = args.service || 'sadafm';
let sha = args.sha;
if (!sha) { try { sha = execSync('git rev-parse --short HEAD').toString().trim(); } catch { sha = 'unknown'; } }
const body = {
  time: Date.now(),
  tags: ['deploy', 'sadafm', `service.name=${service}`, 'deployment.environment=production'],
  text: `Deploy ${service} ${sha}${args.note ? ' — ' + args.note : ''}`,
};
const res = await fetch(`${url}/api/annotations`, {
  method: 'POST',
  headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
  body: JSON.stringify(body),
});
const text = await res.text();
if (!res.ok) { console.error(`Grafana ${res.status}: ${text}`); process.exit(1); }
console.log(`Annotation created: ${body.text} ${text}`);
