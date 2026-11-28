const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('flashgram', {
  login: () => ipcRenderer.invoke('login'),
  dialogs: () => ipcRenderer.invoke('dialogs'),
  openDialog: (id) => ipcRenderer.invoke('open-dialog', id),
  sendMessage: (text) => ipcRenderer.invoke('send-message', text),
  logout: () => ipcRenderer.invoke('logout'),
  answer: (value) => ipcRenderer.invoke('auth-answer', value),
  onPrompt: (handler) => ipcRenderer.on('auth-prompt', (_event, payload) => handler(payload)),
  onError: (handler) => ipcRenderer.on('auth-error', (_event, text) => handler(text)),
  onReady: (handler) => ipcRenderer.on('auth-ready', (_event, me) => handler(me)),
  onDialogs: (handler) => ipcRenderer.on('dialogs', (_event, items) => handler(items)),
  onMessages: (handler) => ipcRenderer.on('messages', (_event, payload) => handler(payload))
});
