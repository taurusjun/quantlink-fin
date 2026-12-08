declare module '*/png-ink.mjs' {
  export function decodePng(path: string): {
    width: number; height: number; channels: number; pixels: Buffer
  }
  export function inkRatio(path: string,
    region: { x0: number; y0: number; x1: number; y1: number }): number
}
