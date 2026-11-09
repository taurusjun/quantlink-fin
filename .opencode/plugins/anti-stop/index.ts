import { Plugin } from "@opencode/plugin"
import { readFileSync } from "node:fs"

/**
 * Anti-stop guard.
 *
 * On every idle transition, check docs/tasks/T-030-progress.md. If the queue
 * still has unchecked implementation items, inject a synthetic continuation
 * prompt into the same session instead of letting the assistant stop.
 *
 * Disable by removing this plugin directory or making the progress ledger have
 * no "- [ ]" entries.
 */
export default Plugin.define({
  id: "quantlink.anti-stop",
  async setup(ctx) {
    const controller = new AbortController()
    const lastNudge = new Map<string, number>()
    const nudgeCount = new Map<string, number>()

    void (async () => {
      for await (const event of ctx.event.subscribe({
        types: ["session.idle"],
        signal: controller.signal,
      })) {
        const sessionID = event.properties?.sessionID
        if (!sessionID) continue
        const now = Date.now()
        const previous = lastNudge.get(sessionID) ?? 0
        if (now - previous < 60_000) continue
        const count = nudgeCount.get(sessionID) ?? 0
        if (count >= 20) continue

        let ledger = ""
        try {
          ledger = readFileSync(
            `${ctx.location.directory}/docs/tasks/T-030-progress.md`,
            "utf8",
          )
        } catch {
          continue
        }
        const unchecked = ledger
          .split("\n")
          .filter((line) => line.trimStart().startsWith("- [ ]"))
        if (unchecked.length === 0) continue

        lastNudge.set(sessionID, now)
        nudgeCount.set(sessionID, count + 1)
        await ctx.session.synthetic({
          sessionID,
          text: [
            "[anti-stop] The T-030 progress ledger still has unchecked items:",
            ...unchecked.slice(0, 20).map((line) => `- ${line.trim().slice(6)}`),
            "",
            "Continue from the first unchecked item. Do not stop to ask for confirmation.",
            "Do not end the turn while this ledger has unchecked items unless a true external block exists.",
          ].join("\n"),
        })
      }
    })()

    return () => controller.abort()
  },
})
