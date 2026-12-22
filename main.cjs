const { app, BrowserWindow, desktopCapturer, dialog, ipcMain, screen, session } =
  require('electron');
const { open, rename, unlink, readdir } = require('node:fs/promises');
const { randomUUID } = require('node:crypto');
const os = require('node:os');
const path = require('node:path');

let win;
let recording;
let quitting = false;

function profile() {
  const cores = os.availableParallelism();
  const ramGiB = os.totalmem() / (1024 ** 3);

  if (cores <= 4 || ramGiB <= 8) {
    return { width: 1280, height: 720, fps: 24, bitrate: 2500000 };
  }
  if (cores >= 12 && ramGiB >= 16) {
    return { width: 1920, height: 1080, fps: 60, bitrate: 7000000 };
  }
  return { width: 1920, height: 1080, fps: 30, bitrate: 4000000 };
}

function guard(event) {
  if (!win || win.isDestroyed() ||
      event.senderFrame !== win.webContents.mainFrame) {
    throw new Error('Yêu cầu không hợp lệ.');
  }
}

async function discard() {
  const current = recording;
  recording = undefined;
  if (!current) return;
  await current.file.close().catch(() => {});
  await unlink(current.temp).catch(() => {});
}

async function cleanOrphanParts() {
  try {
    const dir = app.getPath('videos');
    const names = await readdir(dir);
    await Promise.all(
      names
        .filter((n) => n.startsWith('Man-hinh-') && n.endsWith('.webm.part'))
        .map((n) => unlink(path.join(dir, n)).catch(() => {}))
    );
  } catch {}
}

ipcMain.handle('profile', (event) => {
  guard(event);
  return profile();
});

ipcMain.handle('record:open', async (event) => {
  guard(event);
  if (recording) throw new Error('Đang có bản ghi.');

  const stamp = new Date().toISOString().replace(/[:.]/g, '-');
  const name = `Man-hinh-${stamp}-${randomUUID().slice(0, 8)}.webm`;
  const destination = path.join(app.getPath('videos'), name);
  const temp = `${destination}.part`;
  const file = await open(temp, 'wx');
  recording = { file, temp, destination };
});

ipcMain.handle('record:append', async (event, data) => {
  guard(event);
  if (!recording) throw new Error('Chưa mở tệp ghi.');
  await recording.file.write(Buffer.from(data));
});

ipcMain.handle('record:finish', async (event) => {
  guard(event);
  if (!recording) throw new Error('Không có bản ghi.');
  const current = recording;
  await current.file.close().catch(() => {});
  try {
    await rename(current.temp, current.destination);
  } catch {
    recording = undefined;
    throw new Error(`Không đổi được tên tệp. Dữ liệu nằm tại:\n${current.temp}`);
  }
  recording = undefined;
  return current.destination;
});

ipcMain.handle('record:discard', async (event) => {
  guard(event);
  await discard();
});

ipcMain.handle('record:message', async (event, message, isError) => {
  guard(event);
  await dialog.showMessageBox(win, {
    type: isError ? 'error' : 'info',
    title: 'Float Recorder',
    message: isError ? 'Không thể hoàn tất bản ghi' : 'Đã lưu video',
    detail: String(message)
  });
});

ipcMain.handle('window:close', (event) => {
  guard(event);
  if (!recording && win && !win.isDestroyed()) win.close();
});

const gotLock = app.requestSingleInstanceLock();
if (!gotLock) {
  app.quit();
} else {
  app.whenReady().then(async () => {
    await cleanOrphanParts();

    session.defaultSession.setDisplayMediaRequestHandler((request, callback) => {
      (async () => {
        if (!win || win.isDestroyed() ||
            request.frame !== win.webContents.mainFrame) {
          callback({});
          return;
        }

        const sources = await desktopCapturer.getSources({
          types: ['screen'],
          thumbnailSize: { width: 0, height: 0 },
          fetchWindowIcons: false
        });

        const primaryId = String(screen.getPrimaryDisplay().id);
        const source =
          sources.find((item) => item.display_id === primaryId) ??
          sources[0] ??
          null;

        callback(source ? { video: source } : {});
      })().catch(() => callback({}));
    });

    const area = screen.getPrimaryDisplay().workArea;
    win = new BrowserWindow({
      width: 172,
      height: 58,
      x: area.x + area.width - 188,
      y: area.y + area.height - 74,
      frame: false,
      transparent: true,
      alwaysOnTop: true,
      resizable: false,
      skipTaskbar: true,
      webPreferences: {
        preload: path.join(__dirname, 'preload.cjs'),
        contextIsolation: true,
        nodeIntegration: false,
        sandbox: true,
        backgroundThrottling: false
      }
    });

    win.setAlwaysOnTop(true, 'screen-saver');
    win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
    win.webContents.on('will-navigate', (event) => event.preventDefault());

    win.on('close', (event) => {
      if (recording && !quitting) event.preventDefault();
    });

    win.webContents.on('render-process-gone', () => {
      void discard().finally(() => {
        if (win && !win.isDestroyed()) win.destroy();
      });
    });

    win.loadFile('index.html');
  });
}

app.on('before-quit', async (event) => {
  if (!recording || quitting) return;
  event.preventDefault();
  quitting = true;
  await discard();
  app.quit();
});

app.on('window-all-closed', () => app.quit());
