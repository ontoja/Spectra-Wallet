const byId = (id) => document.getElementById(id)

function show(on) {
  byId('title').textContent = on ? 'Spectra is on' : 'Turn on Spectra in Safari'
  byId('words').textContent = on ? 'Click its moon in the Safari toolbar and scan the code with your phone. You can close this window.' : 'Tick Spectra in Safari Settings, Extensions. Then click its moon in the toolbar and scan the code with your phone.'
}

byId('open').addEventListener('click', () => webkit.messageHandlers.controller.postMessage('open'))
