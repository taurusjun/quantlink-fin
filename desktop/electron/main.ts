import {
  app,
  BrowserWindow,
  Menu,
  Tray,
  globalShortcut,
  ipcMain,
  nativeImage,
  Notification,
  shell,
} from 'electron'
import fs from 'node:fs'
import path from 'node:path'
import { checkForUpdates } from './update'
import { OfflineCache } from './offline'

if (process.env.QF_INSECURE_TLS === '1') {
  app.commandLine.appendSwitch('ignore-certificate-errors')
}

const isDev = !app.isPackaged
const WEB_URL = process.env.QF_WEB_URL ?? (app.isPackaged ? 'https://101.43.54.190:8443' : 'http://127.0.0.1:5173')

type WindowState = { width: number; height: number; x?: number; y?: number }

let mainWindow: BrowserWindow | null = null
let monitorWindow: BrowserWindow | null = null
let tray: Tray | null = null
const extraWindows = new Set<BrowserWindow>()
let offlineCache: OfflineCache | null = null

function stateFile() {
  return path.join(app.getPath('userData'), 'window-state.json')
}

function loadState(): WindowState {
  try {
    return JSON.parse(fs.readFileSync(stateFile(), 'utf8')) as WindowState
  } catch {
    return { width: 1600, height: 1000 }
  }
}

function saveState(win: BrowserWindow) {
  if (win.isDestroyed() || win.isMinimized()) return
  const bounds = win.getBounds()
  try {
    fs.writeFileSync(stateFile(), JSON.stringify(bounds))
  } catch {
    // non-fatal
  }
}

function routeTo(win: BrowserWindow, route: string) {
  if (WEB_URL.startsWith('http://') || WEB_URL.startsWith('https://')) {
    void win.loadURL(`${WEB_URL}${route}`)
    return
  }
  void win.loadFile(path.join(app.getAppPath(), 'web/index.html')).then(() => {
    if (route !== '/') {
      void win.webContents.executeJavaScript(
        `window.history.pushState({}, '', '${route}');window.dispatchEvent(new PopStateEvent('popstate'));`,
      )
    }
  })
}

function createWindow(route = '/', monitor = false): BrowserWindow {
  const state = loadState()
  const win = new BrowserWindow({
    width: state.width,
    height: state.height,
    x: state.x,
    y: state.y,
    minWidth: 1280,
    minHeight: 800,
    backgroundColor: '#0f1218',
    title: monitor ? 'quantlink-fin · 系统监控' : 'quantlink-fin',
    show: false,
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      sandbox: true,
      nodeIntegration: false,
    },
  })

  win.once('ready-to-show', () => win.show())
  win.on('close', () => saveState(win))
  win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }))
  routeTo(win, route)

  if (monitor) {
    win.setAlwaysOnTop(true, 'floating')
    win.setSize(1280, 860)
    win.setTitle('quantlink-fin · 系统监控')
  }
  return win
}

function ensureMainWindow() {
  if (!mainWindow || mainWindow.isDestroyed()) {
    mainWindow = createWindow('/')
  }
  return mainWindow
}

function openMonitor() {
  if (!monitorWindow || monitorWindow.isDestroyed()) {
    monitorWindow = createWindow('/monitor?kiosk=1', true)
  } else {
    monitorWindow.show()
    monitorWindow.focus()
  }
}

function toggleMainWindow() {
  const win = ensureMainWindow()
  if (win.isVisible() && !win.isMinimized()) {
    win.hide()
  } else {
    win.show()
    win.focus()
  }
}

function createTray() {
  const iconPath = path.join(app.getAppPath(), isDev ? 'desktop/assets/icon.png' : 'assets/icon.png')
  const icon = nativeImage.createFromPath(iconPath)
  tray = new Tray(icon.isEmpty() ? nativeImage.createEmpty() : icon)
  tray.setToolTip('quantlink-fin')
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: '显示主窗口', click: () => { ensureMainWindow().show() } },
    { label: '系统监控', click: openMonitor },
    { label: '期权链', click: () => openRoute('/options') },
    { label: '订单/成交', click: () => openRoute('/orders') },
    { type: 'separator' },
    { label: '检查更新', click: () => { void checkForUpdates(true) } },
    { type: 'separator' },
    { label: '退出', click: () => app.quit() },
  ]))
  tray.on('double-click', () => ensureMainWindow().show())
}

function registerShortcuts() {
  globalShortcut.register('CommandOrControl+Shift+Q', toggleMainWindow)
  globalShortcut.register('CommandOrControl+Shift+M', openMonitor)
}

function openRoute(route: string) {
  const allowed = new Set(['/options', '/orders', '/strategies', '/monitor'])
  if (!allowed.has(route)) return false
  if (route === '/monitor') { openMonitor(); return true }
  const win = createWindow(route)
  extraWindows.add(win)
  win.on('closed', () => extraWindows.delete(win))
  return true
}

function registerIpc() {
  ipcMain.handle('app:version', () => app.getVersion())
  ipcMain.handle('update:check', () => checkForUpdates(true))
  ipcMain.handle('offline:save', (_event, kind: string, rows: unknown[]) =>
    offlineCache?.save(kind, rows) ?? false)
  ipcMain.handle('offline:load', (_event, kind: string) =>
    offlineCache?.load(kind) ?? null)
  ipcMain.handle('offline:status', () =>
    offlineCache?.status() ?? { available: false, rows: 0 })
  ipcMain.handle('window:open-route', (_event, route: string) => openRoute(route))
  ipcMain.handle('alert:notify', (_event, title: string, body: string) => {
    if (Notification.isSupported()) {
      new Notification({ title, body, silent: false }).show()
    }
    shell.beep()
    return true
  })
  ipcMain.handle('window:toggle', () => { toggleMainWindow(); return true })
  ipcMain.handle('monitor:open', () => { openMonitor(); return true })
  ipcMain.handle('window:set-always-on-top', (event, value: boolean) => {
    const win = BrowserWindow.fromWebContents(event.sender)
    win?.setAlwaysOnTop(Boolean(value), 'floating')
    return Boolean(value)
  })
}

const gotLock = app.requestSingleInstanceLock()
if (!gotLock) {
  app.quit()
} else {
  app.on('second-instance', () => {
    const win = ensureMainWindow()
    if (win.isMinimized()) win.restore()
    win.show()
    win.focus()
  })

  app.whenReady().then(() => {
    app.setAppUserModelId('com.quantlink.fin')
    offlineCache = new OfflineCache()
    registerIpc()
    mainWindow = createWindow('/')
    createTray()
    registerShortcuts()

    app.on('activate', () => {
      if (BrowserWindow.getAllWindows().length === 0) mainWindow = createWindow('/')
    })
  })
}

app.on('will-quit', () => {
  globalShortcut.unregisterAll()
  offlineCache?.close()
})
app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit()
})
