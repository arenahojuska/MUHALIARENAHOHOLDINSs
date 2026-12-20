package com.tcm;

import com.microsoft.playwright.Page;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * What every screen must have, checked on the real page: text that is easy to read (WCAG AA contrast), a name on every button,
 * link and field, no id used twice, and a ring that shows where the keyboard is.
 */
public final class Looks {

    private Looks() {}

    private static final String PROBLEMS = """
            () => {
              const out = new Set(), lum = (c) => { const f = c.slice(0, 3).map((v) => { v /= 255; return v <= .03928 ? v / 12.92 : ((v + .055) / 1.055) ** 2.4; }); return .2126 * f[0] + .7152 * f[1] + .0722 * f[2]; };
              const ratio = (a, b) => { const x = lum(a), y = lum(b); return (Math.max(x, y) + .05) / (Math.min(x, y) + .05); };
              const parse = (s) => [...s.matchAll(/rgba?\\(([^)]+)\\)/g)].map((m) => { const p = m[1].split(/[ ,\\/]+/).map(Number); return [p[0], p[1], p[2], p[3] ?? 1]; });
              const over = (top, below) => [0, 1, 2].map((i) => top[i] * top[3] + below[i] * (1 - top[3]));
              // the possible colours behind an element: one, or every colour of a gradient
              const behind = (el) => {
                const stack = [];
                for (let e = el; e; e = e.parentElement) {
                  const s = getComputedStyle(e), grad = s.backgroundImage.includes('gradient') ? parse(s.backgroundImage) : [], bg = parse(s.backgroundColor)[0];
                  if (grad.length) { stack.push(grad); if (grad.every((c) => c[3] === 1)) break; }
                  if (bg && bg[3] > 0) { stack.push([bg]); if (bg[3] === 1) break; }
                }
                let all = [[255, 255, 255]];
                for (const layer of stack.reverse()) all = all.flatMap((b) => layer.map((c) => over(c, b)));
                return all;
              };
              const seen = (e) => e.checkVisibility({ opacityProperty: true, visibilityProperty: true }) && e.getClientRects().length > 0;
              const off = (e) => e.closest('[disabled], [aria-disabled=true], [data-disabled=true], [aria-hidden=true], .sc-sr-only, svg, .is-disabled, fieldset:disabled, [inert]');
              const what = (e) => (e.textContent || e.getAttribute('placeholder') || '').trim().slice(0, 50);
              const judge = (e, colour, text) => {
                const s = getComputedStyle(e), size = parseFloat(s.fontSize), big = size >= 24 || (size >= 18.66 && Number(s.fontWeight) >= 700);
                let fade = 1; for (let p = e; p; p = p.parentElement) fade *= Number(getComputedStyle(p).opacity);
                const worst = Math.min(...behind(e).map((b) => ratio(over([...colour.slice(0, 3), colour[3] * fade], b), b)));
                if (worst < (big ? 3 : 4.5) - .02) out.add(`contrast ${worst.toFixed(2)}: “${text}” (${e.tagName.toLowerCase()}.${String(e.className).slice(0, 60)})`);
              };
              const walk = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
              while (walk.nextNode()) {
                const e = walk.currentNode.parentElement;
                if (!walk.currentNode.data.trim() || ['SCRIPT', 'STYLE', 'NOSCRIPT'].includes(e.tagName) || off(e) || !seen(e)) continue;
                judge(e, parse(getComputedStyle(e).color)[0], what(e));
              }
              for (const e of document.querySelectorAll('input, textarea')) {
                if (off(e) || e.disabled || !seen(e) || ['checkbox', 'radio', 'file'].includes(e.type)) continue;
                if (e.value) judge(e, parse(getComputedStyle(e).color)[0], e.value.slice(0, 50));
                else if (e.placeholder) judge(e, parse(getComputedStyle(e, '::placeholder').color)[0], e.placeholder);
              }
              for (const e of document.querySelectorAll('button, a[href], input, textarea, select, [role=button], [role=tab], [role=dialog], [role=switch]')) {
                if (!seen(e) || e.closest('[aria-hidden=true]') || e.type === 'hidden' || (e.type === 'file' && getComputedStyle(e).display === 'none')) continue;
                const by = (e.getAttribute('aria-labelledby') || '').split(/\\s+/).map((i) => i && document.getElementById(i)?.textContent).join('');
                const name = e.getAttribute('aria-label') || by || [...(e.labels || [])].map((l) => l.textContent).join('') || e.textContent || e.querySelector('img[alt]')?.alt || e.getAttribute('title') || '';
                if (!name.trim()) out.add(`no name: ${e.outerHTML.slice(0, 160)}`);
              }
              const ids = [...document.querySelectorAll('[id]')].filter((e) => !e.closest('svg')).map((e) => e.id);
              ids.filter((x, i) => ids.indexOf(x) !== i).forEach((x) => out.add('the id ' + x + ' is used twice'));
              if (!document.title) out.add('the page has no title');
              return [...out];
            }""";

    /** Looks again for 3 seconds, because things that fade in are light for a moment. */
    @SuppressWarnings("unchecked")
    public static void check(Page page, String where) {
        List<String> found = List.of();
        for (int i = 0; i < 12; i++) {
            found = (List<String>) page.evaluate(PROBLEMS);
            if (found.isEmpty()) return;
            page.waitForTimeout(250);
        }
        fail(where + ":\n  " + String.join("\n  ", found));
    }

    /** Tab goes through the page: everything it stops at can be seen, and shows a ring (or a blue border, for fields). */
    public static void keyboard(Page page, String where, int stops) {
        List<String> bad = new ArrayList<>();
        page.evaluate("document.activeElement?.blur()");
        java.util.Set<Object> seen = new java.util.HashSet<>();
        for (int i = 0; i < stops; i++) {
            page.keyboard().press("Tab");
            page.waitForTimeout(120); // a field's border changes colour in a moment
            Object at = page.evaluate("""
                    () => { const e = document.activeElement; if (!e || e === document.body) return null;
                      const ring = (x) => { const s = getComputedStyle(x); return s.outlineStyle !== 'none' && parseFloat(s.outlineWidth) >= 2 && !/, 0\\)$/.test(s.outlineColor) || (x.matches('input, textarea, select') && s.borderTopColor === 'rgb(0, 120, 212)'); };
                      const r = e.getBoundingClientRect(), shown = r.width > 0 && r.bottom > 0 && r.top < innerHeight && r.right > 0 && r.left < innerWidth;
                      const name = (e.getAttribute('aria-label') || e.textContent || e.tagName).trim().slice(0, 40);
                      const ok = ring(e) || [...e.querySelectorAll('*')].some(ring) || (e.parentElement && ring(e.parentElement)) || (e.nextElementSibling && ring(e.nextElementSibling));
                      return (ok ? '' : 'no ring: ') + (shown ? '' : 'out of sight: ') + name; }""");
            if (at == null) break;
            seen.add(at);
            if (at.toString().startsWith("no ring: ") || at.toString().startsWith("out of sight: ")) bad.add(at.toString());
        }
        assertTrue(seen.size() > 3, where + ": Tab reaches things: " + seen);
        assertEquals(List.of(), bad, where);
    }
}
