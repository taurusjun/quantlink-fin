import { app } from 'electron'
import path from 'node:path'

type SqliteDb = {
  exec: (sql: string) => void
  prepare: (sql: string) => {
    run: (...params: unknown[]) => unknown
    all: (...params: unknown[]) => unknown[]
  }
  close: () => void
}

export class OfflineCache {
  private db: SqliteDb | null = null

  constructor() {
    try {
      // node:sqlite is available in the Node version bundled with Electron 45.
      // It is experimental, so keep the require local and fail soft.
      // eslint-disable-next-line @typescript-eslint/no-var-requires
      const sqlite = require('node:sqlite') as { DatabaseSync: new (file: string) => SqliteDb }
      const file = path.join(app.getPath('userData'), 'offline.db')
      this.db = new sqlite.DatabaseSync(file)
      this.db.exec(`
        CREATE TABLE IF NOT EXISTS cache (
          kind TEXT NOT NULL,
          id TEXT NOT NULL,
          payload TEXT NOT NULL,
          updated_at INTEGER NOT NULL,
          PRIMARY KEY (kind, id)
        );
        CREATE TABLE IF NOT EXISTS meta (
          key TEXT PRIMARY KEY,
          value TEXT NOT NULL
        );
      `)
    } catch {
      this.db = null
    }
  }

  available() {
    return this.db !== null
  }

  save(kind: string, rows: unknown[]) {
    if (!this.db) return false
    const statement = this.db.prepare(
      'INSERT OR REPLACE INTO cache (kind, id, payload, updated_at) VALUES (?, ?, ?, ?)',
    )
    const now = Date.now()
    this.db.exec('BEGIN')
    try {
      rows.forEach((row, index) => {
        const id = typeof row === 'object' && row !== null && 'id' in row
          ? String((row as { id: unknown }).id)
          : String(index)
        statement.run(kind, id, JSON.stringify(row), now)
      })
      this.db!.exec('COMMIT')
    } catch (ex) {
      this.db!.exec('ROLLBACK')
      throw ex
    }
    return true
  }

  load(kind: string): unknown[] | null {
    if (!this.db) return null
    const rows = this.db.prepare('SELECT payload FROM cache WHERE kind = ? ORDER BY id').all(kind)
    return rows.map((row) => JSON.parse((row as { payload: string }).payload))
  }

  status() {
    if (!this.db) return { available: false, rows: 0 }
    const rows = this.db.prepare('SELECT COUNT(*) AS n FROM cache').all()
    return { available: true, rows: Number((rows[0] as { n: number }).n) }
  }

  close() {
    this.db?.close()
    this.db = null
  }
}
