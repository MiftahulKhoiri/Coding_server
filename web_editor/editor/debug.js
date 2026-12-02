// Breakpoint (gutter merah ●, ketuk untuk pasang/lepas) dan sorotan baris yang sedang dieksekusi debugger.
import { StateField, StateEffect, RangeSet } from "@codemirror/state";
import { gutter, GutterMarker, EditorView, Decoration } from "@codemirror/view";

export const toggleBp = StateEffect.define();     // posisi awal baris
export const setBps = StateEffect.define();       // [nomor baris]
export const setDebugLine = StateEffect.define(); // nomor baris (0 = hapus sorotan)

class BpMarker extends GutterMarker {
  toDOM() {
    const s = document.createElement("span");
    s.textContent = "●";
    s.className = "cs-bp";
    return s;
  }
}
const bpMarker = new BpMarker();
class BpSpacer extends GutterMarker {
  toDOM() { const s = document.createElement("span"); s.textContent = "●"; s.style.visibility = "hidden"; return s; }
}

export const bpField = StateField.define({
  create() { return RangeSet.empty; },
  update(set, tr) {
    set = set.map(tr.changes);
    for (const e of tr.effects) {
      if (e.is(toggleBp)) {
        let has = false;
        set.between(e.value, e.value, (from) => { if (from === e.value) has = true; });
        set = has ? set.update({ filter: (from) => from !== e.value }) : set.update({ add: [bpMarker.range(e.value)], sort: true });
      } else if (e.is(setBps)) {
        const doc = tr.state.doc;
        const lines = [...new Set(e.value)].filter((n) => n >= 1 && n <= doc.lines).sort((a, b) => a - b);
        set = RangeSet.of(lines.map((n) => bpMarker.range(doc.line(n).from)));
      }
    }
    return set;
  },
});

/** Nomor baris (1-based, urut) semua breakpoint di state. */
export function bpLines(state) {
  const f = state.field(bpField, false);
  if (!f) return [];
  const out = new Set();
  f.between(0, state.doc.length, (from) => { out.add(state.doc.lineAt(from).number); });
  return [...out].sort((a, b) => a - b);
}

const debugLineDeco = Decoration.line({ class: "cs-debug-line" });
export const debugLineField = StateField.define({
  create() { return Decoration.none; },
  update(deco, tr) {
    deco = deco.map(tr.changes);
    for (const e of tr.effects) {
      if (e.is(setDebugLine)) {
        deco = e.value > 0 && e.value <= tr.state.doc.lines
          ? Decoration.set([debugLineDeco.range(tr.state.doc.line(e.value).from)]) : Decoration.none;
      }
    }
    return deco;
  },
  provide: (f) => EditorView.decorations.from(f),
});

/** Ekstensi gutter breakpoint; onToggle(view) dipanggil setelah breakpoint berubah lewat ketukan. */
export function breakpointGutter(onToggle) {
  return [
    bpField, debugLineField,
    gutter({
      class: "cs-bp-gutter",
      markers: (v) => v.state.field(bpField),
      initialSpacer: () => new BpSpacer(),
      domEventHandlers: {
        mousedown(view, line) {
          view.dispatch({ effects: toggleBp.of(line.from) });
          onToggle(view);
          return true;
        },
      },
    }),
    EditorView.baseTheme({
      ".cs-bp-gutter .cm-gutterElement": { cursor: "pointer", padding: "0 3px", color: "#e51400", fontSize: "0.85em" },
      ".cs-debug-line": { backgroundColor: "rgba(255, 196, 0, 0.28) !important", outline: "1px solid rgba(255,196,0,.6)" },
    }),
  ];
}
