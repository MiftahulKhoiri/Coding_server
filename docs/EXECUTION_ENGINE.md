# Execution Engine

## Engine & versi aktual (diuji di Raspberry Pi 5, 1 Des 2026)
| Engine | Ekstensi | Build | Run | Versi di Pi |
|---|---|---|---|---|
| python | .py | `py_compile` (cek sintaks) | `python3 -u file` | Python 3.13.5 |
| javascript | .js .mjs .cjs | `node --check` | `node --max-old-space-size=N file` | v26.13.1 |
| php | .php | `php -l` | `php -d memory_limit=N file` | PHP 8.3.14 (static, ~/.local/opt/php) |
| go | .go | `go build -o build/app` (modul `go.mod` bila ada) | binary | go1.24.4 linux/arm64 |
| c | .c | `gcc -std=c17 -O2 -Wall -Wextra -lm` | binary | gcc 14.2.0 |
| cpp | .cpp .cc .cxx | `g++ -std=c++17 -O2 -Wall -Wextra` | binary | g++ 14.2.0 |
| java | .java | `javac -d build/classes` | `java -Xmx… -XX:+UseSerialGC -cp … Main` (paket dideteksi) | OpenJDK 21.0.13 |
| csharp | .cs | csproj sementara + `dotnet build` | `dotnet app.dll` | .NET SDK 8.0.428 (~/.dotnet) |
| sql | .sql | cek kelengkapan pernyataan | jalankan ke `<nama>.db` (atau `--db path`) & cetak tabel | SQLite 3.46.1 |
| web | .html .htm .css | – | URL pratinjau | browser |
| shell | .sh .bash | `bash -n` | `bash file` | bash 5.2.37 |
| typescript | .ts .mts .cts | `tsc --noEmit` (atau `tsc -p tsconfig.json`) | `node tsx/cli.mjs file` | TypeScript 7.0.2 + tsx, Node v26.13.1 (~/.local/opt/typescript) |
| rust | .rs | `rustc --edition 2021 -o build/app`; `Cargo.toml` → `cargo build` | binary / `cargo run` | rustc 1.100.1 (~/.local/opt/rust) |
| lua | .lua | `loadfile` (cek sintaks) | `lua file` | Lua 5.4.9 (kompilasi sumber, ~/.local/opt/lua) |
| perl | .pl .pm | `perl -c` | `perl file` | perl 5.40.1 (sistem) |
| ruby | .rb | `ruby -wc` | `ruby file` (`GEM_HOME=.gems` proyek) | Ruby 4.0.10 (kompilasi sumber, ~/.local/opt/ruby) |
| dart | .dart | `dart compile kernel -o build/app.dill` | `dart run app.dill` | Dart SDK 3.14.2 (~/.local/opt/dart) |
| zig | .zig | `zig build-exe`; `build.zig` → `zig build` | binary / `zig build run` | Zig 0.17.1 (~/.local/opt/zig) |

Status `AVAILABLE` hanya diberikan setelah perintah versi benar-benar berhasil dijalankan
(`GET /api/v1/system/engines?refresh=true`, atau `scripts/health_check.py --engines`).

## C/C++: satu file, multi-file, Makefile, CMake
Untuk file `.c`/`.cpp` yang dijalankan, engine mencari dari folder file ke atas (maks. akar proyek):

| Ditemukan | Build | Run |
|---|---|---|
| `CMakeLists.txt` (teratas) | `cmake -S … -B <cache>/_cmake_<hash> -G Ninja -DCMAKE_EXPORT_COMPILE_COMMANDS=ON` + `cmake --build` | executable ELF terbaru di build dir |
| `Makefile` / `makefile` / `GNUmakefile` | `make -C <folder> -jN` | `make -s run ARGS=…` bila target `run:` ada, selain itu executable ELF terbaru |
| tidak ada | `g++/gcc` semua sumber sebahasa di folder + subfolder (`-I` folder, `include/`, `inc/`) | `<cache>/app` |

Mode otomatis: file lain yang juga punya `main()` tidak ikut dikompilasi (folder latihan berisi banyak program
tetap jalan per file). Menjalankan file tanpa `main()` memakai satu-satunya `main()` yang ditemukan (naik ke folder
induk bila perlu); bila ada beberapa, server meminta membuka file `main()` yang dimaksud (`multiple_mains`).
`compile_commands.json` hasil CMake dipakai clangd untuk analisis editor.

## Sumber daya & keamanan per job
- Antrean: `CS_MAX_CONCURRENT_JOBS` (2) berjalan bersamaan, `CS_MAX_QUEUED_JOBS` (20) menunggu; lebih dari itu → 503 `queue_full`.
- RAM bebas < `CS_MIN_FREE_MEMORY_MB` (512) → job ditunda hingga 30 dtk lalu ditolak (`low_memory`).
- Timeout run `CS_RUN_TIMEOUT` (60 dtk, bisa diminta hingga 10×), build `CS_BUILD_TIMEOUT` (300 dtk) → `TIMEOUT`.
- RAM per job `CS_MEMORY_LIMIT_MB` (1024): watchdog RSS seluruh pohon proses (+ `RLIMIT_AS` untuk C/C++/Python/PHP/SQL; `-Xmx`, `--max-old-space-size`, `GCHeapHardLimit` untuk JVM/Node/.NET).
- `RLIMIT_CPU`, `RLIMIT_FSIZE` (256 MB per file), core dump mati, `nice 10`.
- Output dibatasi `CS_OUTPUT_LIMIT_BYTES` (1 MB) lalu ditandai `truncated`.
- Perintah selalu berupa **daftar argumen** tervalidasi (tidak ada shell string). Path file divalidasi berada di proyek.
- Semua dijalankan di sandbox bubblewrap (lihat SECURITY.md). Artefak build di `workspace/cache/builds/<proyek>/<bahasa>/<nama>/`.

## Menambah bahasa
Buat `backend/engines/<x>_engine.py` turunan `BaseEngine`, isi `language_id`, `extensions`, `executables`,
`build_steps()`/`run_steps()`, daftarkan di `registry.py`, tambah template di `project_service.TEMPLATES`, dan tes di `tests/test_engines.py`.
