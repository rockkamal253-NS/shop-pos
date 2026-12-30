# ShopPOS documentation

Diagrams are written in [Mermaid](https://mermaid.js.org/), so they render on GitHub and in the IntelliJ
Markdown preview (Settings → Languages & Frameworks → Markdown → enable Mermaid), and they change in the
same pull request as the code they describe.

| Document | What it explains |
|---|---|
| [architecture.md](architecture.md) | Deployment, layers and packages, how an HTMX request works, what lives in memory |
| [use-cases.md](use-cases.md) | Who uses the system and every use case, with its URL and the rules it enforces |
| [flows.md](flows.md) | Step-by-step sequences (checkout, scan, void, stock adjustment, login, password change) and state machines |
| [data-model.md](data-model.md) | Tables, relationships, constraints, and how stock movements form the stock ledger |
| [security.md](security.md) | Who may open which URL, login lockout and throttle, sessions, headers, error handling |
| [launch.md](launch.md) | First launch on a new server: database, settings, first admin, setting up the shop |
| [backup.md](backup.md) | Nightly encrypted PostgreSQL backups, keys, the copy to a second place, the dashboard warning, monthly restore checks, and full restore steps |
| [branches-plan.md](branches-plan.md) | **Plan, not built yet:** how the app can grow to several branches, step by step |

## Keeping these accurate

A change that alters a flow, a rule, a table or a URL updates the matching diagram in the same PR.
These documents describe `main` after the review fixes (PR #36, migration `V3`), TASK-17 to TASK-20, TASK-14D1 (audit log, migration `V4`), TASK-22 (void reason, migration `V5`), TASK-23 (profit report), TASK-25 (day closing, migration `V6`), TASK-26 (security fixes), TASK-27 (partial returns, migration `V7`), TASK-28 (audit log page and pager fix), TASK-29 (backup script and restore check), TASK-30 (controllers use services), TASK-31 (one sale per checkout, migration `V8`), TASK-24 (user check on every page, logins over a restart), and TASK-32 (browsers keep CSS, JS and fonts). Code references are given as
`Class.method` so they can be found with IntelliJ's *Search Everywhere*.
