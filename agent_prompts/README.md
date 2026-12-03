# Prompt Peran AI Agent

Satu file **Markdown (.md)** per prompt. Setiap peran AI Agent (Perencana, Pelaksana, Peninjau) memakai satu
prompt yang dipilih di APK: **AI Pengaturan → AI Agent → Peran model → Prompt**. Prompt peran ditambahkan ke
aturan dasar agent (format JSON tool, daftar tool) saat peran itu bekerja.

| File | Arti |
|---|---|
| `prompt_planner_asli.md` | Prompt asli Perencana |
| `prompt_executor_asli.md` | Prompt asli Pelaksana |
| `prompt_reviewer_asli.md` | Prompt asli Peninjau |
| `prompt_<peran>_<nama>.md` | Prompt buatan pengguna (dibuat dari APK: Prompt baru / Salin) |

Prompt **asli** ditulis ulang dari kode server setiap start: tidak bisa diubah atau dihapus, tapi bisa disalin
lalu salinannya diedit. Prompt buatan pengguna bisa diubah dan dihapus; file-nya di-commit & di-push otomatis
ke GitHub (sama seperti `model_profiles/`, dimatikan dengan `CS_MODEL_PROFILES_GIT=0`).

## Format

```markdown
---
nama: Perencana teliti
peran: planner
---
Isi prompt apa adanya. Boleh beberapa baris, daftar, atau contoh kode,
tanpa perlu escape seperti di JSON.
```

`peran` harus `planner`, `executor`, atau `reviewer`, dan harus sama dengan bagian `<peran>` di nama file.
Kenapa Markdown, bukan JSON: teks prompt panjang dan banyak baris; di JSON setiap baris baru dan tanda kutip
harus di-escape (`\n`, `\"`) sehingga sulit diedit manual. Model AI juga paling terbiasa membaca Markdown.

Folder bisa dipindah dengan `CS_AGENT_PROMPTS_DIR`.
