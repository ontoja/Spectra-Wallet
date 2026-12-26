(function () {
  'use strict';
  if (window.top !== window || location.protocol !== 'https:') return;
  var bridge = window.spectraBridge;
  if (!bridge || window.__spectraWallet) return;
  Object.defineProperty(window, '__spectraWallet', { value: true });

  var CHAIN = '__CHAIN__';
  var ICON = '__ICON__';
  var FEATURES = ['solana:signAndSendTransaction', 'solana:signTransaction', 'solana:signMessage'];
  var waiting = new Map();
  var counter = 0;
  var accounts = [];
  var listeners = new Set();

  bridge.addEventListener('message', function (event) {
    var reply;
    try {
      reply = JSON.parse(event.data);
    } catch (ignored) {
      return;
    }
    var found = waiting.get(reply.id);
    if (!found) return;
    waiting.delete(reply.id);
    if (reply.error) {
      var error = new Error(reply.error.message);
      error.code = reply.error.code;
      found.reject(error);
    } else {
      found.resolve(reply);
    }
  });

  function call(method, body) {
    return new Promise(function (resolve, reject) {
      counter += 1;
      var id = counter;
      waiting.set(id, { resolve: resolve, reject: reject });
      body.id = id;
      body.method = method;
      bridge.postMessage(JSON.stringify(body));
    });
  }

  function encode(bytes) {
    var text = '';
    for (var i = 0; i < bytes.length; i += 1) text += String.fromCharCode(bytes[i]);
    return btoa(text);
  }

  function decode(text) {
    var raw = atob(text);
    var bytes = new Uint8Array(raw.length);
    for (var i = 0; i < raw.length; i += 1) bytes[i] = raw.charCodeAt(i);
    return bytes;
  }

  function Account(address, publicKey) {
    Object.defineProperties(this, {
      address: { value: address, enumerable: true },
      publicKey: { get: function () { return publicKey.slice(); }, enumerable: true },
      chains: { get: function () { return [CHAIN]; }, enumerable: true },
      features: { get: function () { return FEATURES.slice(); }, enumerable: true },
      label: { value: 'Spectra', enumerable: true },
      icon: { value: ICON, enumerable: true }
    });
    Object.freeze(this);
  }

  function emit() {
    var shown = accounts.slice();
    listeners.forEach(function (listener) {
      try {
        listener({ accounts: shown });
      } catch (ignored) {}
    });
  }

  function addresses(inputs) {
    return inputs.map(function (input) {
      return input && input.account ? String(input.account.address) : '';
    });
  }

  function chainOf(inputs) {
    for (var i = 0; i < inputs.length; i += 1) if (inputs[i] && inputs[i].chain) return String(inputs[i].chain);
    return null;
  }

  function payloads(inputs, key) {
    return inputs.map(function (input) {
      return encode(input[key]);
    });
  }

  function connect(input) {
    return call('connect', { silent: !!(input && input.silent) }).then(function (reply) {
      var given = reply.accounts || [];
      var changed = given.length !== accounts.length || given.some(function (item, i) {
        return item.address !== accounts[i].address;
      });
      if (changed) {
        accounts = given.map(function (item) {
          return new Account(item.address, decode(item.publicKey));
        });
        emit();
      }
      return { accounts: accounts.slice() };
    });
  }

  function disconnect() {
    return call('disconnect', {}).then(function () {
      if (accounts.length) {
        accounts = [];
        emit();
      }
    });
  }

  function on(event, listener) {
    if (event !== 'change') return function () {};
    listeners.add(listener);
    return function () {
      listeners.delete(listener);
    };
  }

  function signTransaction() {
    var inputs = Array.prototype.slice.call(arguments);
    if (!inputs.length) return Promise.resolve([]);
    return call('signTransaction', {
      accounts: addresses(inputs),
      chain: chainOf(inputs),
      transactions: payloads(inputs, 'transaction')
    }).then(function (reply) {
      return reply.signed.map(function (item) {
        return { signedTransaction: decode(item) };
      });
    });
  }

  function signAndSendTransaction() {
    var inputs = Array.prototype.slice.call(arguments);
    if (!inputs.length) return Promise.resolve([]);
    var options = inputs[0].options || {};
    return call('signAndSendTransaction', {
      accounts: addresses(inputs),
      chain: chainOf(inputs),
      transactions: payloads(inputs, 'transaction'),
      options: {
        skipPreflight: !!options.skipPreflight,
        minContextSlot: typeof options.minContextSlot === 'number' ? options.minContextSlot : null,
        commitment: options.preflightCommitment || options.commitment || null,
        serial: options.mode === 'serial'
      }
    }).then(function (reply) {
      return reply.signatures.map(function (item) {
        return { signature: decode(item) };
      });
    });
  }

  function signMessage() {
    var inputs = Array.prototype.slice.call(arguments);
    if (!inputs.length) return Promise.resolve([]);
    return call('signMessage', {
      accounts: addresses(inputs),
      messages: payloads(inputs, 'message')
    }).then(function (reply) {
      return reply.signed.map(function (item) {
        var all = decode(item);
        return {
          signedMessage: all.slice(0, all.length - 64),
          signature: all.slice(all.length - 64),
          signatureType: 'ed25519'
        };
      });
    });
  }

  var features = Object.freeze({
    'standard:connect': Object.freeze({ version: '1.0.0', connect: connect }),
    'standard:disconnect': Object.freeze({ version: '1.0.0', disconnect: disconnect }),
    'standard:events': Object.freeze({ version: '1.0.0', on: on }),
    'solana:signAndSendTransaction': Object.freeze({
      version: '1.0.0',
      supportedTransactionVersions: Object.freeze(['legacy', 0]),
      signAndSendTransaction: signAndSendTransaction
    }),
    'solana:signTransaction': Object.freeze({
      version: '1.0.0',
      supportedTransactionVersions: Object.freeze(['legacy', 0]),
      signTransaction: signTransaction
    }),
    'solana:signMessage': Object.freeze({ version: '1.0.0', signMessage: signMessage })
  });

  var wallet = Object.freeze({
    version: '1.0.0',
    name: 'Spectra',
    icon: ICON,
    chains: Object.freeze([CHAIN]),
    features: features,
    get accounts() {
      return accounts.slice();
    }
  });

  function register(api) {
    try {
      api.register(wallet);
    } catch (ignored) {}
  }

  try {
    window.dispatchEvent(new CustomEvent('wallet-standard:register-wallet', { detail: register }));
  } catch (ignored) {}
  try {
    window.addEventListener('wallet-standard:app-ready', function (event) {
      register(event.detail);
    });
  } catch (ignored) {}
})();
