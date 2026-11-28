const { app, BrowserWindow, ipcMain } = require('electron');
const fs = require('fs');
const path = require('path');

const RSA = require('teleproto/crypto/RSA');
const { StringSession } = require('teleproto/sessions/StringSession');
const { TelegramClient } = require('teleproto/client/TelegramClient');
const { NewMessage } = require('teleproto/events');

const API_ID = 4;
const API_HASH = '014b35b6184100b085b0d0572f9b5103';
const DC_ID = 2;
const DC_HOST = '89.169.12.230';
const DC_PORT = 2398;
const EXPECTED_RSA_FINGERPRINT = '9108310574071551964';

let win;
let client;
let session;
let starting;
let pendingPrompt;
const dialogsById = new Map();
let currentDialog = null;

function send(channel, payload) {
  if (win && win.webContents) win.webContents.send(channel, payload);
}

function ask(kind, hint) {
  return new Promise((resolve) => {
    pendingPrompt = resolve;
    send('auth-prompt', { kind, hint: hint || '' });
  });
}

function normalizePhone(value) {
  return String(value || '').replace(/[^\d+]/g, '');
}

async function saveSession() {
  try {
    fs.writeFileSync(sessionPath(), session.save());
  } catch (err) {
    send('auth-error', `Session save failed: ${err && err.message ? err.message : String(err)}`);
  }
}

function sessionPath() {
  return path.join(app.getPath('userData'), 'flashgram.session');
}

async function ensureClient() {
  if (client) return client;
  const pem = fs.readFileSync(path.join(__dirname, 'server-rsa.pem'), 'utf8');
  const fingerprint = await RSA.addServerKey(pem);
  if (fingerprint.toString() !== EXPECTED_RSA_FINGERPRINT) {
    throw new Error(`Unexpected server RSA fingerprint ${fingerprint.toString()}`);
  }

  let saved = '';
  try {
    saved = fs.readFileSync(sessionPath(), 'utf8');
  } catch (_) {
    saved = '';
  }
  session = new StringSession(saved);
  session.setDC(DC_ID, DC_HOST, DC_PORT);

  client = new TelegramClient(session, API_ID, API_HASH, {
    connectionRetries: 5,
    timeout: 20,
    useWSS: false
  });
  return client;
}

async function startClient() {
  if (starting) return starting;
  starting = (async () => {
    const tg = await ensureClient();
    await tg.start({
      phoneNumber: async () => normalizePhone(await ask('phone', 'Enter your phone number with country code')),
      phoneCode: async () => String(await ask('code', 'Enter the code from the Flashgram bot')).trim(),
      password: async () => String(await ask('password', 'Enter your 2FA password')).trim(),
      onError: (err) => send('auth-error', err && err.message ? err.message : String(err))
    });
    await saveSession();
    const me = await tg.getMe();
    send('auth-ready', {
      id: String(me.id),
      name: [me.firstName, me.lastName].filter(Boolean).join(' ') || me.username || 'Flashgram user',
      username: me.username || ''
    });
    client.addEventHandler((event) => {
      if (event.message && currentDialog && String(event.message.peerId?.userId || event.message.peerId?.chatId || event.message.peerId?.channelId || '') === currentDialog) {
        refreshMessages();
      }
    }, new NewMessage({}));
    return tg;
  })();
  try {
    return await starting;
  } finally {
    starting = null;
  }
}

async function requireClient() {
  if (!client) await startClient();
  return client;
}

function dialogTitle(dialog) {
  const entity = dialog.entity || {};
  return dialog.title || [entity.firstName, entity.lastName].filter(Boolean).join(' ') || entity.title || `Chat ${dialog.id}`;
}

function serializeMessage(message) {
  return {
    id: String(message.id),
    outgoing: Boolean(message.out),
    text: message.message || '',
    date: message.date ? new Date(message.date * 1000).toLocaleString() : ''
  };
}

async function refreshDialogs() {
  const tg = await requireClient();
  dialogsById.clear();
  const dialogs = await tg.getDialogs({ limit: 100 });
  const out = [];
  for (const dialog of dialogs) {
    const id = String(dialog.id);
    dialogsById.set(id, dialog);
    out.push({
      id,
      title: dialogTitle(dialog),
      unread: dialog.unreadCount || 0,
      preview: (dialog.message && dialog.message.message) || ''
    });
  }
  send('dialogs', out);
  return out;
}

async function refreshMessages() {
  if (!currentDialog) return [];
  const dialog = dialogsById.get(currentDialog);
  if (!dialog) return [];
  const tg = await requireClient();
  const messages = await tg.getMessages(dialog.entity, { limit: 50 });
  const out = messages.map(serializeMessage).reverse();
  send('messages', { dialogId: currentDialog, items: out });
  return out;
}

ipcMain.handle('auth-answer', (_event, value) => {
  if (!pendingPrompt) return false;
  const resolve = pendingPrompt;
  pendingPrompt = null;
  resolve(value);
  return true;
});

ipcMain.handle('login', async () => {
  try {
    await startClient();
    return { ok: true };
  } catch (err) {
    const message = err && err.message ? err.message : String(err);
    send('auth-error', message);
    return { ok: false, error: message };
  }
});

ipcMain.handle('dialogs', async () => {
  try {
    return { ok: true, items: await refreshDialogs() };
  } catch (err) {
    const message = err && err.message ? err.message : String(err);
    send('auth-error', message);
    return { ok: false, error: message };
  }
});

ipcMain.handle('open-dialog', async (_event, dialogId) => {
  try {
    currentDialog = String(dialogId);
    return { ok: true, items: await refreshMessages() };
  } catch (err) {
    const message = err && err.message ? err.message : String(err);
    send('auth-error', message);
    return { ok: false, error: message };
  }
});

ipcMain.handle('send-message', async (_event, text) => {
  try {
    const dialog = dialogsById.get(currentDialog);
    if (!dialog) throw new Error('No dialog selected');
    const tg = await requireClient();
    await tg.sendMessage(dialog.entity, String(text || ''));
    await refreshMessages();
    return { ok: true };
  } catch (err) {
    const message = err && err.message ? err.message : String(err);
    send('auth-error', message);
    return { ok: false, error: message };
  }
});

ipcMain.handle('logout', async () => {
  try {
    if (client) await client.destroy();
  } catch (_) {
    // ignore
  }
  client = null;
  currentDialog = null;
  dialogsById.clear();
  try {
    fs.unlinkSync(sessionPath());
  } catch (_) {
    // ignore
  }
  return { ok: true };
});

function createWindow() {
  win = new BrowserWindow({
    width: 1180,
    height: 780,
    minWidth: 860,
    minHeight: 560,
    title: 'Flashgram',
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false
    }
  });
  win.loadFile(path.join(__dirname, 'renderer', 'index.html'));
}

app.whenReady().then(() => {
  createWindow();
  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) createWindow();
  });
});

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit();
});
