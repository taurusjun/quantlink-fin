/**
 * Minimal PNG ink measurement (8-bit RGB/RGBA, non-interlaced).
 *
 * Screenshot read-back is an unreliable acceptance signal on some hosts, so the
 * desk checks assert on decoded pixels instead: "does this region contain text
 * ink" is objective, while a downscaled preview may not show it.
 */
import { readFileSync } from 'node:fs'
import { inflateSync } from 'node:zlib'

export function decodePng(path) {
  const buffer = readFileSync(path)
  let pos = 8
  let width = 0
  let height = 0
  let colorType = 0
  const idat = []
  while (pos < buffer.length) {
    const length = buffer.readUInt32BE(pos)
    const type = buffer.toString('ascii', pos + 4, pos + 8)
    const data = buffer.subarray(pos + 8, pos + 8 + length)
    if (type === 'IHDR') {
      width = data.readUInt32BE(0)
      height = data.readUInt32BE(4)
      colorType = data[9]
    } else if (type === 'IDAT') {
      idat.push(data)
    } else if (type === 'IEND') {
      break
    }
    pos += 12 + length
  }
  const channels = colorType === 6 ? 4 : colorType === 2 ? 3 : 1
  const raw = inflateSync(Buffer.concat(idat))
  const stride = width * channels
  const pixels = Buffer.alloc(stride * height)
  let cursor = 0
  for (let y = 0; y < height; y++) {
    const filter = raw[cursor++]
    const line = raw.subarray(cursor, cursor + stride)
    cursor += stride
    const current = pixels.subarray(y * stride, (y + 1) * stride)
    const previous = y > 0 ? pixels.subarray((y - 1) * stride, y * stride) : Buffer.alloc(stride)
    for (let x = 0; x < stride; x++) {
      const left = x >= channels ? current[x - channels] : 0
      const above = previous[x]
      const upperLeft = x >= channels ? previous[x - channels] : 0
      let value = line[x]
      if (filter === 1) value += left
      else if (filter === 2) value += above
      else if (filter === 3) value += (left + above) >> 1
      else if (filter === 4) {
        const estimate = left + above - upperLeft
        const pa = Math.abs(estimate - left)
        const pb = Math.abs(estimate - above)
        const pc = Math.abs(estimate - upperLeft)
        value += pa <= pb && pa <= pc ? left : pb <= pc ? above : upperLeft
      }
      current[x] = value & 0xff
    }
  }
  return { width, height, channels, pixels }
}

/**
 * Fraction of pixels in the rectangle that are neither the page background nor
 * white: text/lines/charts count as ink.
 */
export function inkRatio(path, { x0, y0, x1, y1 }) {
  const image = decodePng(path)
  let ink = 0
  let total = 0
  for (let y = Math.max(0, y0); y < Math.min(y1, image.height); y++) {
    for (let x = Math.max(0, x0); x < Math.min(x1, image.width); x++) {
      const i = (y * image.width + x) * image.channels
      const r = image.pixels[i]
      const g = image.pixels[i + 1]
      const b = image.pixels[i + 2]
      const nearWhite = r > 246 && g > 246 && b > 246
      const canvas = Math.abs(r - 243) < 3 && Math.abs(g - 245) < 3 && Math.abs(b - 249) < 3
      if (!nearWhite && !canvas) ink++
      total++
    }
  }
  return total === 0 ? 0 : ink / total
}
