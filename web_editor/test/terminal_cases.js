// Kasus uji terminal (xterm.js + API window.CS_TERM) dengan WebSocket palsu. Tiap fungsi -> true atau pesan gagal.
const SENT = [];
let sock = null;
class FakeWS {
  constructor(url) { this.url = url; this.readyState = 1; sock = this; }
  send(t) { SENT.push(JSON.parse(t)); }
  close() { this.readyState = 3; this.onclose && this.onclose(); }
}
window.WebSocket = FakeWS;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
// Tunggu sampai teks muncul (render xterm berjalan per frame animasi).
async function until(pred, ms = 3000) {
  const end = Date.now() + ms;
  while (Date.now() < end) { if (pred()) return true; await wait(50); }
  return pred();
}
const emit = (m) => sock.onmessage({ data: JSON.stringify(m) });
const CASES = {
  "terminal terpasang & punya layar": () => {
    const el = document.querySelector(".xterm-screen");
    return (!!window.CS_TERM && !!el && el.getBoundingClientRect().width > 50) || "layar xterm tidak ada";
  },
  "connect: kirim ukuran (resize) saat terhubung": async () => {
    CS_TERM.connect("ws://palsu/ws/terminal");
    sock.onopen();
    await wait(200);
    const r = SENT.filter((m) => m.type === "resize").pop();
    return (r && r.cols >= 10 && r.rows >= 3) || "resize: " + JSON.stringify(SENT);
  },
  "output dari server tampil di layar": async () => {
    emit({ type: "output", data: "halo dunia\r\nbaris dua\r\n" });
    const ok = await until(() => CS_TERM.text().includes("baris dua"));
    return (ok && CS_TERM.text().startsWith("halo dunia")) || "buffer: " + JSON.stringify(CS_TERM.text().slice(0, 200));
  },
  "warna ANSI & exit ditulis": async () => {
    emit({ type: "output", data: "\x1b[31mmerah\x1b[0m\r\n" });
    emit({ type: "exit", exit_code: 0 });
    const ok = await until(() => CS_TERM.text().includes("sesi selesai, exit 0"));
    const lines = CS_TERM.text().split("\n");
    const row = lines.findIndex((l) => l.startsWith("merah"));
    return (ok && row >= 0 && CS_TERM.fgAt(row, 0) === 1) || "buffer: " + JSON.stringify(lines.slice(0, 8)) +
      " fg=" + (row >= 0 ? CS_TERM.fgAt(row, 0) : "?");
  },
  "sendKey & sendText mengirim input": () => {
    SENT.length = 0;
    CS_TERM.sendKey("CTRL_C"); CS_TERM.sendKey("UP"); CS_TERM.sendText("ls\r");
    const d = SENT.filter((m) => m.type === "input").map((m) => m.data);
    return JSON.stringify(d) === JSON.stringify(["\x03", "\x1b[A", "ls\r"]) || JSON.stringify(d);
  },
  "setOptions: tema terang & ukuran huruf": async () => {
    CS_TERM.setOptions({ theme: "light", fontSize: 18 });
    await wait(200);
    const bg = getComputedStyle(document.body).backgroundColor;
    return bg === "rgb(250, 250, 250)" || "latar: " + bg;
  },
  "fit: ukuran baru dikirim setelah huruf membesar": async () => {
    SENT.length = 0;
    CS_TERM.fit();
    await wait(200);
    const r = SENT.filter((m) => m.type === "resize").pop();
    return (r && r.cols >= 10) || "tidak ada resize: " + JSON.stringify(SENT);
  },
  "CTRL sekali pakai: CTRL lalu ketik c = Ctrl+C": () => {
    SENT.length = 0;
    const seen = [];
    window.AndroidBridge = window.AndroidBridge || {};
    CS_TERM.setModifiers({ ctrl: true });
    CS_TERM.input("c");
    CS_TERM.input("c");  // modifier sudah mati: c biasa
    const d = SENT.filter((m) => m.type === "input").map((m) => m.data);
    return (JSON.stringify(d) === JSON.stringify(["\x03", "c"]) && !CS_TERM.modifiers().ctrl) || JSON.stringify(d);
  },
  "ALT + huruf = ESC + huruf; CTRL+/ dan CTRL+-": () => {
    SENT.length = 0;
    CS_TERM.setModifiers({ alt: true }); CS_TERM.input("x");
    CS_TERM.setModifiers({ ctrl: true }); CS_TERM.pressText("/");
    CS_TERM.setModifiers({ ctrl: true }); CS_TERM.pressText("-");
    CS_TERM.pressText("-");
    const d = SENT.filter((m) => m.type === "input").map((m) => m.data);
    return JSON.stringify(d) === JSON.stringify(["\x1bx", "\x1f", "\x1f", "-"]) || JSON.stringify(d);
  },
  "tombol panah/HOME/PGDN dengan & tanpa modifier": () => {
    SENT.length = 0;
    CS_TERM.press("UP"); CS_TERM.press("HOME"); CS_TERM.press("PGDN"); CS_TERM.press("TAB"); CS_TERM.press("ESC");
    CS_TERM.setModifiers({ ctrl: true }); CS_TERM.press("LEFT");
    CS_TERM.setModifiers({ alt: true }); CS_TERM.press("RIGHT");
    CS_TERM.setModifiers({ ctrl: true, alt: true }); CS_TERM.press("PGUP");
    CS_TERM.press("DOWN");
    const d = SENT.filter((m) => m.type === "input").map((m) => m.data);
    const want = ["\x1b[A", "\x1b[H", "\x1b[6~", "\t", "\x1b", "\x1b[1;5D", "\x1b[1;3C", "\x1b[5;7~", "\x1b[B"];
    return JSON.stringify(d) === JSON.stringify(want) || JSON.stringify(d);
  },
  "mode kursor aplikasi (vim/less): panah = ESC O A": async () => {
    SENT.length = 0;
    emit({ type: "output", data: "\x1b[?1h" });  // DECCKM aktif
    await until(() => false, 300);
    CS_TERM.press("UP");
    emit({ type: "output", data: "\x1b[?1l" });
    await until(() => false, 300);
    CS_TERM.press("UP");
    const d = SENT.filter((m) => m.type === "input").map((m) => m.data);
    return JSON.stringify(d) === JSON.stringify(["\x1bOA", "\x1b[A"]) || JSON.stringify(d);
  },
  "clear & disconnect": () => {
    CS_TERM.clear();
    CS_TERM.disconnect();
    return sock.readyState === 3 || "socket masih terbuka";
  },
};
