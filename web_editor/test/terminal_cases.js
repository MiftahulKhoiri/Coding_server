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
  "clear & disconnect": () => {
    CS_TERM.clear();
    CS_TERM.disconnect();
    return sock.readyState === 3 || "socket masih terbuka";
  },
};
