(function () {
  'use strict';
  if (window.top !== window || location.protocol !== 'https:' || window.__spectraWallet) return;
  Object.defineProperty(window, '__spectraWallet', { value: true });

  var CHAIN = '';
  var ICON = 'data:image/svg+xml;base64,PHN2ZyB4bWxucz0iaHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmciIHZpZXdCb3g9IjAgMCAxMDggMTA4Ij48cmVjdCB3aWR0aD0iMTA4IiBoZWlnaHQ9IjEwOCIgcng9IjMyIiBmaWxsPSIjMEIwNjEyIi8+PHBhdGggZmlsbD0iI0IxOENGRiIgdHJhbnNmb3JtPSJ0cmFuc2xhdGUoLTEyLjMgLTE4LjgpIHNjYWxlKDEuMykiIGQ9Ik03Mi41MzYgNjMuODY5QTIxIDIxIDAgMSAxIDQ3LjY0NCAzMy45ODVBMTkuNTAwNiAxOS41MDA2IDAgMCAwIDcyLjUzNiA2My44NjlaIi8+PC9zdmc+';
  var FEATURES = ['solana:signAndSendTransaction', 'solana:signTransaction', 'solana:signMessage'];
  var waiting = new Map();
  var counter = 0;
  var accounts = [];
  var listeners = new Set();
  var post = window.postMessage.bind(window);

  window.addEventListener('message', function (event) {
    if (event.source !== window || !event.data || event.data.spectra !== 'page') return;
    var reply = event.data;
    if (reply.left) {
      left();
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
      found.resolve(reply.result);
    }
  });

  function call(method, body) {
    return new Promise(function (resolve, reject) {
      counter += 1;
      var id = counter;
      waiting.set(id, { resolve: resolve, reject: reject });
      body.method = method;
      post({ spectra: 'wallet', id: id, body: body }, location.origin);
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

  function make() {
    return Object.freeze({
      version: '1.0.0',
      name: 'Spectra',
      icon: ICON,
      chains: Object.freeze([CHAIN]),
      features: features,
      get accounts() {
        return accounts.slice();
      }
    });
  }

  function announceSolana() {
    var wallet = make();
    function register(api) {
      try {
        api.register(wallet);
      } catch (ignored) {}
    }
    try {
      window.dispatchEvent(new CustomEvent('wallet-standard:register-wallet', { detail: register }));
    } catch (ignored) {}
    window.addEventListener('wallet-standard:app-ready', function (event) {
      register(event.detail);
    });
  }

  var hooks = new Map();
  var known = [];
  var provider = {
    isSpectra: true,
    chainId: null,
    networkVersion: null,
    selectedAddress: null,
    isConnected: function () {
      return true;
    },
    request: function (given) {
      if (!given || typeof given.method !== 'string') return Promise.reject(Object.assign(new Error('Spectra can\u2019t read this request.'), { code: -32602 }));
      return call('ethereum', { name: given.method, params: given.params }).then(function (result) {
        if (given.method === 'eth_requestAccounts' || given.method === 'eth_accounts') shown(result);
        if (given.method === 'wallet_requestPermissions') provider.request({ method: 'eth_accounts' });
        if (given.method === 'wallet_revokePermissions') shown([]);
        return result;
      });
    },
    enable: function () {
      return provider.request({ method: 'eth_requestAccounts' });
    },
    send: function (method, params) {
      if (typeof method === 'string') return provider.request({ method: method, params: params });
      return provider.sendAsync(method, params);
    },
    sendAsync: function (body, done) {
      provider.request(body).then(function (result) {
        done(null, { id: body.id, jsonrpc: '2.0', result: result });
      }, function (error) {
        done(error, { id: body && body.id, jsonrpc: '2.0', error: { code: error.code, message: error.message } });
      });
    },
    on: function (name, listener) {
      if (!hooks.has(name)) hooks.set(name, []);
      hooks.get(name).push({ call: listener });
      return provider;
    },
    once: function (name, listener) {
      if (!hooks.has(name)) hooks.set(name, []);
      hooks.get(name).push({ call: listener, once: true });
      return provider;
    },
    removeListener: function (name, listener) {
      var list = hooks.get(name) || [];
      for (var i = 0; i < list.length; i += 1) {
        if (list[i].call === listener) {
          list.splice(i, 1);
          break;
        }
      }
      return provider;
    },
    removeAllListeners: function (name) {
      if (name === undefined) hooks.clear();
      else hooks.delete(name);
      return provider;
    }
  };
  provider.addListener = provider.on;
  provider.off = provider.removeListener;

  function tell(name, value) {
    (hooks.get(name) || []).slice().forEach(function (hook) {
      if (hook.once) provider.removeListener(name, hook.call);
      try {
        hook.call.call(provider, value);
      } catch (ignored) {}
    });
  }

  function shown(list) {
    if (list[0] === known[0]) return;
    known = list.slice();
    provider.selectedAddress = known[0] || null;
    tell('accountsChanged', known.slice());
  }

  function left() {
    if (accounts.length) {
      accounts = [];
      emit();
    }
    shown([]);
  }

  function announceEthereum() {
    var detail = Object.freeze({
      info: Object.freeze({ uuid: 'ab51c6a4-6a6a-4b0e-9a0b-2f2c6b6f7d11', name: 'Spectra', icon: ICON, rdns: 'pl.adixlink.spectra' }),
      provider: provider
    });
    function announce() {
      window.dispatchEvent(new CustomEvent('eip6963:announceProvider', { detail: detail }));
    }
    window.addEventListener('eip6963:requestProvider', announce);
    announce();
    if (!window.ethereum) {
      try {
        Object.defineProperty(window, 'ethereum', { value: provider, configurable: true, writable: true });
        window.dispatchEvent(new Event('ethereum#initialized'));
      } catch (ignored) {}
    }
  }

  call('setup', {}).then(function (setup) {
    if (!setup) return;
    CHAIN = setup.solana;
    provider.chainId = setup.ethereum;
    provider.networkVersion = String(Number(setup.ethereum));
    announceSolana();
    announceEthereum();
    tell('connect', { chainId: setup.ethereum });
  }, function () {});
})();
