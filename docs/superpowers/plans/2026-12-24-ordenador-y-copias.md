# Eco 1.2 Implementation Plan

**Spec:** `docs/superpowers/specs/2026-12-24-ordenador-y-copias-design.md` · **Execution:** nativa, en esta sesión.

## Review Focus
- Se corta el wifi a mitad: nada a medias; al reintentar sigue donde estaba.
- Código mal escrito: mensaje claro; tras cinco fallos, código nuevo.
- Otro aparato con el mismo puerto o que se hace pasar por el móvil: rechazado.
- Dos sonidos con el mismo nombre, o con caracteres prohibidos en Windows: ambos se exportan.
- Copia dañada o manipulada (`../`, archivos enormes): rechazada sin tocar la biblioteca.

## Tasks
- [x] 1. core `photoPostAsVideo`, `PageResult.NoSound`
- [x] 2. core `Export.kt`: `exportNames`, `playlistFile`; `Backup.kt`: `writeBackup`, `readBackup`; `Library.merge`, `Listening.merge`
- [x] 3. core `sync/`: `PairingCode`, `SyncServer` (HTTP mínimo sobre un SSLServerSocket), `Operation`
- [x] 4. app: `PhoneIdentity` (certificado), `Transfer` (exportar/recuperar), `ComputerScreen`
- [x] 5. desktop/src-tauri: `client.rs` (buscar, emparejar, sincronizar), `store.rs`, `main.rs`
- [x] 6. desktop/ui: interfaz
- [x] 7. Instalador y pruebas cruzadas (servidor Kotlin real con cliente Rust real; cliente bajo Wine)
