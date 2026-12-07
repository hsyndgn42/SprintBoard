// Derives the dark theme from the light stylesheets so the two never drift apart:
// every colour in a screen stylesheet gets a dark counterpart chosen by its role
// (surface, text or line). Runs automatically before `npm run build`.
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'src');
const out = path.join(root, 'theme-dark.generated.css');
// print.css styles paper output; it stays light whatever the screen theme is.
const skipFiles = new Set(['print.css', 'theme-dark.css', 'theme-dark.generated.css']);
// Hand-tuned in theme-dark.css, so generated values must not compete with them.
const tunedTokens = /^--(sb|oc)-/;

// ---------- colour model ----------
const clamp = (v, lo = 0, hi = 1) => Math.min(hi, Math.max(lo, v));
function hexToRgb(hex) {
  let h = hex.slice(1);
  if (h.length <= 4) h = [...h].map(c => c + c).join('');
  const n = parseInt(h.slice(0, 6), 16);
  return {r: n >> 16 & 255, g: n >> 8 & 255, b: n & 255, a: h.length === 8 ? parseInt(h.slice(6), 16) / 255 : 1};
}
function rgbToHsl({r, g, b, a}) {
  r /= 255; g /= 255; b /= 255;
  const max = Math.max(r, g, b), min = Math.min(r, g, b), l = (max + min) / 2;
  let h = 0, s = 0;
  if (max !== min) {
    const d = max - min;
    s = l > .5 ? d / (2 - max - min) : d / (max + min);
    h = (max === r ? (g - b) / d + (g < b ? 6 : 0) : max === g ? (b - r) / d + 2 : (r - g) / d + 4) * 60;
  }
  return {h, s, l, a};
}
function hslToCss({h, s, l, a}) {
  s = clamp(s); l = clamp(l);
  const k = n => (n + h / 30) % 12, f = n => l - s * Math.min(l, 1 - l) * Math.max(-1, Math.min(k(n) - 3, 9 - k(n), 1));
  const [r, g, b] = [f(0), f(8), f(4)].map(v => Math.round(v * 255));
  if (a < 1) return `rgba(${r},${g},${b},${+a.toFixed(3)})`;
  return '#' + [r, g, b].map(v => v.toString(16).padStart(2, '0')).join('');
}

// A dusk slate rather than black: surfaces step up in lightness the way paper layers
// do in the light theme, and text is a soft white instead of pure white.
const SURFACE = {h: 215, s: .29, l: .165};
const surface = c => ({...SURFACE, a: c.a});
function background(c) {
  const {h, s, l} = c;
  if (l >= .985) return surface(c);
  if (l >= .9) return s >= .45 && l < .975 ? {h, s: Math.min(s, .42), l: .2, a: c.a} : {h, s: Math.min(s, .24), l: .195 + (.985 - l) * .3, a: c.a};
  if (l >= .7) return {h, s: Math.min(s, .45), l: .26, a: c.a};
  if (l >= .25) return c;
  return {h, s, l: l * .75, a: c.a};
}
function text(c) {
  const {h, s, l} = c;
  // Dark navy or wine headings read as text, not as accents.
  if (s < .3 || l < .3) {
    if (l < .3) return {h, s: Math.min(s, .2), l: .89 - l * .25, a: c.a};
    if (l < .62) return {h, s: Math.min(s, .18), l: .62 + (l - .3) * .4, a: c.a};
    return l >= .85 ? c : {h, s, l: Math.max(l, .66), a: c.a};
  }
  return l < .6 ? {h, s: Math.min(s, .85), l: .7, a: c.a} : c;
}
function line(c) {
  const {h, s, l} = c;
  if (l >= .985) return surface(c);
  if (l >= .75) return s >= .45 ? {h, s: .4, l: .32, a: c.a} : {h, s: Math.min(s, .22), l: .24 + (1 - l) * .45, a: c.a};
  if (l >= .25) return {h, s: Math.min(s, .8), l: Math.max(l, .55), a: c.a};
  return {h, s, l: .4, a: c.a};
}
function shadow(c) {
  if (c.l >= .85) return surface(c);
  return c.l < .3 ? {...c, a: Math.min(.6, c.a * 1.6)} : c;
}
const roles = {
  bg: background, fg: text, bd: line, shadow,
  fill: c => c.l >= .85 ? background(c) : c.l < .35 ? text(c) : c,
  stroke: c => c.l >= .75 ? line(c) : c.l < .35 ? text(c) : c,
};
function roleOf(prop) {
  if (prop.startsWith('--')) {
    if (/bg|surface|soft|fill|paper|wash|tint/.test(prop)) return 'bg';
    if (/border|line|rule|grid|divider/.test(prop)) return 'bd';
    if (/text|ink|fg|muted|label|color/.test(prop)) return 'fg';
    return 'auto';
  }
  if (/^background/.test(prop)) return 'bg';
  if (/^(color|caret-color|text-decoration-color|-webkit-text-fill-color)$/.test(prop)) return 'fg';
  if (/^(border|outline|column-rule)/.test(prop)) return 'bd';
  if (/shadow$/.test(prop)) return 'shadow';
  if (prop === 'fill' || prop === 'stroke') return prop;
  return null;
}
const colorPattern = /#[0-9a-fA-F]{8}\b|#[0-9a-fA-F]{6}\b|#[0-9a-fA-F]{3,4}\b|rgba?\(\s*\d+(?:\.\d+)?[\s,]+\d+(?:\.\d+)?[\s,]+\d+(?:\.\d+)?(?:\s*[,/]\s*[\d.]+%?)?\s*\)|\bwhite\b/g;
function parseColor(token) {
  if (token === 'white') return {r: 255, g: 255, b: 255, a: 1};
  if (token[0] === '#') return hexToRgb(token);
  const n = token.match(/[\d.]+%?/g).map(x => x.endsWith('%') ? parseFloat(x) / 100 : parseFloat(x));
  return {r: n[0], g: n[1], b: n[2], a: n[3] ?? 1};
}
function mapValue(prop, value) {
  const role = roleOf(prop);
  if (!role || (/url\(/.test(value) && !/gradient/.test(value))) return null;
  const mapped = value.replace(colorPattern, token => {
    const c = rgbToHsl(parseColor(token));
    const r = role === 'auto' ? (c.l >= .7 ? 'bg' : c.l < .4 ? 'fg' : null) : role;
    return r ? hslToCss(roles[r](c)) : token;
  });
  return mapped === value ? null : mapped;
}

// ---------- tiny CSS reader: rules, nested at-rules, strings, comments ----------
function parse(css) {
  css = css.replace(/\/\*[\s\S]*?\*\//g, '');
  let i = 0;
  // Returns the index just past the block that starts after css[from-1] === '{'.
  function skipBlock(from) {
    let depth = 1, quote = '';
    for (let j = from; j < css.length; j++) {
      const ch = css[j];
      if (quote) { if (ch === '\\') j++; else if (ch === quote) quote = ''; continue; }
      if (ch === '"' || ch === "'") quote = ch;
      else if (ch === '{') depth++;
      else if (ch === '}' && --depth === 0) return j;
    }
    return css.length;
  }
  function block(end) {
    const nodes = [];
    let buf = '', quote = '';
    while (i < end) {
      const ch = css[i];
      if (quote) { buf += ch; if (ch === quote) quote = ''; i++; continue; }
      if (ch === '"' || ch === "'") { quote = ch; buf += ch; i++; continue; }
      if (ch === '{') {
        const head = buf.trim(); buf = '';
        const close = skipBlock(i + 1);
        if (head.startsWith('@')) { i++; nodes.push({type: 'at', head, children: block(close)}); }
        else nodes.push({type: 'rule', selector: head, decls: splitDecls(css.slice(i + 1, close))});
        i = close + 1;
        continue;
      }
      if (ch === ';' || ch === '}') { buf = ''; i++; continue; }
      buf += ch; i++;
    }
    return nodes;
  }
  return block(css.length);
}
function splitDecls(body) {
  const decls = [];
  let buf = '', depth = 0, quote = '';
  for (const ch of body + ';') {
    if (quote) { buf += ch; if (ch === quote) quote = ''; continue; }
    if (ch === '"' || ch === "'") { quote = ch; buf += ch; continue; }
    if (ch === '(') depth++; else if (ch === ')') depth--;
    if (ch === ';' && depth === 0) {
      const k = buf.indexOf(':');
      if (k > 0) decls.push({prop: buf.slice(0, k).trim().toLowerCase(), value: buf.slice(k + 1).trim()});
      buf = '';
    } else buf += ch;
  }
  return decls;
}

// ---------- selectors ----------
function splitTop(text) {
  const parts = []; let buf = '', depth = 0;
  for (const ch of text) {
    if (ch === '(' || ch === '[') depth++; else if (ch === ')' || ch === ']') depth--;
    if (ch === ',' && depth === 0) { parts.push(buf); buf = ''; } else buf += ch;
  }
  parts.push(buf);
  return parts.map(p => p.trim()).filter(Boolean);
}
function darkSelector(selector, host) {
  let s = selector.trim();
  const deep = s.startsWith('::ng-deep');
  s = s.replace(/::ng-deep\s*/g, '');
  if (host) {
    const hosted = /:host/.test(s);
    s = s.replace(/:host-context\(([^)]*)\)/g, '$1 ' + host).replace(/:host\(([^)]*)\)/g, host + '$1').replace(/:host\b/g, host);
    // Emulated encapsulation keeps component rules inside the component; a bare p must not leak app-wide.
    if (!hosted && !deep) s = host + ' ' + s;
  } else if (/:host/.test(s)) return null;
  s = s.trim();
  if (!s || /^(from|to|\d+%)$/.test(s)) return null;
  // Component styles carry one extra attribute per compound; the dark rule must outweigh that.
  const compounds = s.split(/\s*[\s>+~]\s*/).filter(Boolean).length;
  const boost = '[data-theme="dark"]' + '[data-theme]'.repeat(compounds);
  const first = s.match(/^(html|:root)(?=$|[\s.#:[>+~])/);
  return first ? first[1] + boost + s.slice(first[1].length) : 'html' + boost + ' ' + s;
}

// ---------- emit ----------
function emit(nodes, host, indent) {
  let css = '';
  for (const node of nodes) {
    if (node.type === 'at') {
      if (!/^@(media|supports|container|layer)\b/.test(node.head) || /^@media\s+print\b/.test(node.head)) continue;
      const inner = emit(node.children, host, indent + ' ');
      if (inner) css += `${indent}${node.head}{\n${inner}${indent}}\n`;
      continue;
    }
    const decls = node.decls
      .filter(d => !tunedTokens.test(d.prop))
      .map(d => {
        const v = mapValue(d.prop, d.value);
        if (v) return `${d.prop}:${v}`;
        // Re-emit untouched colour declarations so a boosted generic dark rule (.btn) cannot beat a more specific light one (.btn.primary).
        return !d.prop.startsWith('--') && roleOf(d.prop) ? `${d.prop}:${d.value}` : '';
      })
      .filter(Boolean);
    if (!decls.length) continue;
    const selectors = splitTop(node.selector).map(s => darkSelector(s, host)).filter(Boolean);
    if (selectors.length) css += `${indent}${selectors.join(',')}{${decls.join(';')}}\n`;
  }
  return css;
}

function walk(dir, list = []) {
  for (const name of fs.readdirSync(dir)) {
    const full = path.join(dir, name);
    if (fs.statSync(full).isDirectory()) walk(full, list); else list.push(full);
  }
  return list;
}
const files = walk(root);
const hostOf = new Map();
const inline = [];
for (const file of files.filter(f => f.endsWith('.ts') && !f.endsWith('.spec.ts'))) {
  const source = fs.readFileSync(file, 'utf8');
  for (const component of source.matchAll(/@Component\(\{([\s\S]*?)\}\)\s*export class/g)) {
    const meta = component[1];
    // Routed components without a selector are rendered as <ng-component>.
    const tag = meta.match(/selector\s*:\s*['"]([^'"]+)['"]/)?.[1] || 'ng-component';
    if (!tag) continue;
    // Unencapsulated components already write global selectors, so they get no host scoping.
    const host = /ViewEncapsulation\.None/.test(meta) ? undefined : tag;
    for (const url of meta.matchAll(/['"](\.{1,2}\/[^'"]+\.css)['"]/g)) { const key = path.resolve(path.dirname(file), url[1]); hostOf.set(key, hostOf.has(key) && hostOf.get(key) !== host ? (host && hostOf.get(key) ? `:is(${hostOf.get(key).replace(/^:is\(|\)$/g, '')},${host})` : undefined) : host); }
    const styles = meta.match(/styles\s*:\s*\[\s*`([\s\S]*?)`\s*\]/) || meta.match(/styles\s*:\s*`([\s\S]*?)`/);
    if (styles) inline.push({name: path.relative(root, file), css: styles[1].replace(/\\'/g, "'"), host});
  }
}
const sources = files.filter(f => f.endsWith('.css') && !skipFiles.has(path.basename(f)))
  .map(f => ({name: path.relative(root, f), css: fs.readFileSync(f, 'utf8'), host: hostOf.get(f)}))
  .concat(inline)
  .sort((a, b) => a.name.localeCompare(b.name));

let body = '';
for (const source of sources) {
  const css = emit(parse(source.css), source.host, ' ');
  if (css) body += ` /* ${source.name.replace(/\\/g, '/')} */\n${css}`;
}
const banner = '/* Generated by tools/dark-theme.mjs from the light stylesheets. Do not edit: change the light CSS or theme-dark.css. */\n';
const result = `${banner}@media screen{\n${body}}\n`;
const previous = fs.existsSync(out) ? fs.readFileSync(out, 'utf8') : '';
if (previous !== result) fs.writeFileSync(out, result);
console.log(`dark theme: ${sources.length} stylesheets -> ${path.relative(process.cwd(), out)} (${Math.round(result.length / 1024)} KB)`);
