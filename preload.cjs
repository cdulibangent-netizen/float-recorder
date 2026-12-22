const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('floatRecorder', {
  profile: () => ipcRenderer.invoke('profile'),
  open: () => ipcRenderer.invoke('record:open'),
  append: (data) => ipcRenderer.invoke('record:append', data),
  finish: () => ipcRenderer.invoke('record:finish'),
  discard: () => ipcRenderer.invoke('record:discard'),
  message: (message, isError = false) =>
    ipcRenderer.invoke('record:message', message, isError),
  close: () => ipcRenderer.invoke('window:close')
});
