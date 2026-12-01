// Pemetaan bahasa -> ekstensi CodeMirror.
import { StreamLanguage } from "@codemirror/language";
import { python } from "@codemirror/lang-python";
import { javascript } from "@codemirror/lang-javascript";
import { php } from "@codemirror/lang-php";
import { go } from "@codemirror/lang-go";
import { cpp } from "@codemirror/lang-cpp";
import { java } from "@codemirror/lang-java";
import { sql, SQLite } from "@codemirror/lang-sql";
import { html } from "@codemirror/lang-html";
import { css } from "@codemirror/lang-css";
import { json } from "@codemirror/lang-json";
import { xml } from "@codemirror/lang-xml";
import { yaml } from "@codemirror/lang-yaml";
import { markdown } from "@codemirror/lang-markdown";
import { csharp, kotlin, dart, clike } from "@codemirror/legacy-modes/mode/clike";
import { rust } from "@codemirror/legacy-modes/mode/rust";
import { lua } from "@codemirror/legacy-modes/mode/lua";
import { perl } from "@codemirror/legacy-modes/mode/perl";
import { ruby } from "@codemirror/legacy-modes/mode/ruby";
import { toml } from "@codemirror/legacy-modes/mode/toml";
import { shell } from "@codemirror/legacy-modes/mode/shell";
import { http } from "@codemirror/legacy-modes/mode/http";

const EXT = {
  py: "python", js: "javascript", mjs: "javascript", cjs: "javascript", ts: "typescript", tsx: "typescript", jsx: "javascript", mts: "typescript", cts: "typescript", php: "php",
  go: "go", c: "c", h: "c", cpp: "cpp", cc: "cpp", cxx: "cpp", hpp: "cpp", java: "java", cs: "csharp",
  sql: "sql", html: "html", htm: "html", css: "css", scss: "css", json: "json", jsonc: "json", xml: "xml", csproj: "xml", yaml: "yaml",
  yml: "yaml", md: "markdown", sh: "shell", bash: "shell", http: "http", kt: "kotlin",
  rs: "rust", lua: "lua", pl: "perl", pm: "perl", rb: "ruby", gemspec: "ruby", dart: "dart", zig: "zig", toml: "toml",
};

function words(s) {
  const o = {};
  for (const w of s.split(" ")) o[w] = true;
  return o;
}

// Zig tidak ada di legacy-modes: cukup pewarnaan dasar gaya C (kata kunci, tipe, string, komentar //).
const zig = clike({
  name: "zig",
  keywords: words("addrspace align allowzero and anyframe anytype asm async await break callconv catch comptime const " +
    "continue defer else enum errdefer error export extern fn for if inline linksection noalias noinline nosuspend " +
    "opaque or orelse packed pub resume return struct suspend switch test threadlocal try union unreachable " +
    "usingnamespace var volatile while"),
  types: words("i8 u8 i16 u16 i32 u32 i64 u64 i128 u128 isize usize f16 f32 f64 f80 f128 bool void noreturn type " +
    "anyerror anyopaque comptime_int comptime_float c_int c_uint c_long c_ulong c_char"),
  atoms: words("true false null undefined"),
  multiLineStrings: false,
  hooks: {
    "@": (stream) => { stream.eatWhile(/[\w]/); return "builtin"; },
  },
});

export function detectLanguage(filename) {
  const m = /\.([^.]+)$/.exec(filename || "");
  return (m && EXT[m[1].toLowerCase()]) || "text";
}

export function languageExtension(lang) {
  switch (lang) {
    case "python": return python();
    case "javascript": return javascript();
    case "typescript": return javascript({ typescript: true });
    case "php": return php();
    case "go": return go();
    case "c": case "cpp": return cpp();
    case "java": return java();
    case "csharp": return StreamLanguage.define(csharp);
    case "kotlin": return StreamLanguage.define(kotlin);
    case "rust": return StreamLanguage.define(rust);
    case "lua": return StreamLanguage.define(lua);
    case "perl": return StreamLanguage.define(perl);
    case "ruby": return StreamLanguage.define(ruby);
    case "dart": return StreamLanguage.define(dart);
    case "zig": return StreamLanguage.define(zig);
    case "toml": return StreamLanguage.define(toml);
    case "sql": return sql({ dialect: SQLite });
    case "html": return html();
    case "css": return css();
    case "json": return json();
    case "xml": return xml();
    case "yaml": return yaml();
    case "markdown": return markdown();
    case "shell": return StreamLanguage.define(shell);
    case "http": return StreamLanguage.define(http);
    default: return [];
  }
}

// Pola definisi sederhana untuk "document symbols" & "go to definition" (bukan language server).
export const SYMBOL_PATTERNS = {
  python: [/^\s*(?:async\s+)?def\s+([A-Za-z_]\w*)/, /^\s*class\s+([A-Za-z_]\w*)/],
  javascript: [/function\s*\*?\s*([A-Za-z_$][\w$]*)\s*\(/, /^\s*class\s+([A-Za-z_$][\w$]*)/,
    /^\s*(?:export\s+)?(?:const|let|var)\s+([A-Za-z_$][\w$]*)\s*=\s*(?:async\s*)?(?:\([^)]*\)|[A-Za-z_$][\w$]*)\s*=>/],
  php: [/function\s+([A-Za-z_]\w*)\s*\(/, /^\s*(?:abstract\s+|final\s+)?class\s+([A-Za-z_]\w*)/],
  go: [/^func\s+(?:\([^)]*\)\s*)?([A-Za-z_]\w*)\s*\(/, /^type\s+([A-Za-z_]\w*)\s+/],
  c: [/^[A-Za-z_][\w\s\*]*?\b([A-Za-z_]\w*)\s*\([^;]*\)\s*\{?\s*$/, /^\s*(?:typedef\s+)?struct\s+([A-Za-z_]\w*)/],
  cpp: [/^[A-Za-z_][\w\s\*&:<>,]*?\b([A-Za-z_]\w*)\s*\([^;]*\)\s*(?:const\s*)?\{?\s*$/, /^\s*(?:class|struct)\s+([A-Za-z_]\w*)/],
  java: [/^\s*(?:public|private|protected|static|\s)*(?:class|interface|enum|record)\s+([A-Za-z_]\w*)/,
    /^\s*(?:public|private|protected|static|final|synchronized|\s)+[\w<>\[\], ]+\s+([A-Za-z_]\w*)\s*\([^;]*$/],
  csharp: [/^\s*(?:public|private|internal|protected|static|sealed|abstract|partial|\s)*(?:class|interface|struct|enum|record)\s+([A-Za-z_]\w*)/,
    /^\s*(?:public|private|internal|protected|static|async|override|virtual|\s)+[\w<>\[\], ?]+\s+([A-Za-z_]\w*)\s*\(/],
  sql: [/^\s*CREATE\s+(?:TABLE|VIEW|INDEX|TRIGGER)\s+(?:IF\s+NOT\s+EXISTS\s+)?["`]?([A-Za-z_]\w*)/i],
  shell: [/^\s*(?:function\s+)?([A-Za-z_][\w-]*)\s*\(\)\s*\{?/],
  rust: [/^\s*(?:pub(?:\([^)]*\))?\s+)?(?:async\s+)?(?:unsafe\s+)?fn\s+([A-Za-z_]\w*)/,
    /^\s*(?:pub(?:\([^)]*\))?\s+)?(?:struct|enum|trait|type|mod)\s+([A-Za-z_]\w*)/],
  lua: [/^\s*(?:local\s+)?function\s+([A-Za-z_][\w.:]*)\s*\(/, /^\s*(?:local\s+)?([A-Za-z_]\w*)\s*=\s*function\b/],
  perl: [/^\s*sub\s+([A-Za-z_]\w*)/, /^\s*package\s+([\w:]+)/],
  ruby: [/^\s*def\s+(?:self\.)?([A-Za-z_]\w*[?!=]?)/, /^\s*(?:class|module)\s+([A-Z]\w*)/],
  dart: [/^\s*(?:abstract\s+)?(?:class|mixin|enum|extension)\s+([A-Za-z_]\w*)/,
    /^\s*(?:static\s+)?(?:Future<[^>]*>|[\w<>?,\s]+?)\s+([A-Za-z_]\w*)\s*\([^;]*\)\s*(?:async\s*)?\{/],
  zig: [/^\s*(?:pub\s+)?(?:export\s+)?(?:inline\s+)?fn\s+([A-Za-z_]\w*)/, /^\s*(?:pub\s+)?const\s+([A-Za-z_]\w*)\s*=\s*(?:struct|enum|union)/],
};
SYMBOL_PATTERNS.typescript = SYMBOL_PATTERNS.javascript;
