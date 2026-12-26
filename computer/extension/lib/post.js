const REPLACED = 4001
const STEPS = [500, 1000, 2000, 5000, 10_000]

export class Post {
  constructor(address, channel, heard, changed) {
    this.url = `${address.replace(/\/$/, '').replace(/^http/, 'ws')}/v1/link/${channel}/desk`
    this.channel = channel
    this.heard = heard
    this.changed = changed
    this.outbox = new Map()
    this.tries = 0
    this.peer = false
    this.running = false
  }

  start() {
    if (this.running) return
    this.running = true
    this.connect()
  }

  stop() {
    this.running = false
    clearTimeout(this.again)
    clearInterval(this.beat)
    this.socket?.close(1000)
    this.socket = undefined
    this.peer = false
  }

  send(id, body, life, swap = false) {
    return new Promise((kept, failed) => {
      this.outbox.get(id)?.failed(new Error('replaced'))
      this.outbox.set(id, { frame: JSON.stringify({ put: body, id, life, swap }), kept, failed })
      this.start()
      this.push(id)
    })
  }

  push(id) {
    if (this.socket?.readyState === WebSocket.OPEN) this.socket.send(this.outbox.get(id).frame)
  }

  forget(id) {
    this.outbox.get(id)?.failed(new Error('stopped'))
    this.outbox.delete(id)
  }

  connect() {
    if (!this.running) return
    let socket
    try {
      socket = new WebSocket(this.url)
    } catch {
      return this.retry()
    }
    this.socket = socket
    socket.onopen = () => {
      this.tries = 0
      for (const id of this.outbox.keys()) this.push(id)
      clearInterval(this.beat)
      this.beat = setInterval(() => socket.readyState === WebSocket.OPEN && socket.send('ping'), 20_000)
      this.changed(true, this.peer)
    }
    socket.onmessage = ({ data }) => this.socket === socket && this.read(socket, data)
    socket.onclose = ({ code }) => {
      if (this.socket !== socket) return
      clearInterval(this.beat)
      this.socket = undefined
      this.peer = false
      this.changed(false, false)
      if (code === REPLACED) this.running = false
      this.retry()
    }
  }

  retry() {
    if (!this.running) return
    clearTimeout(this.again)
    this.again = setTimeout(() => this.connect(), STEPS[Math.min(this.tries++, STEPS.length - 1)])
  }

  async read(socket, data) {
    if (data === 'pong') return
    let frame
    try {
      frame = JSON.parse(data)
    } catch {
      return
    }
    if (typeof frame.peer === 'boolean') {
      this.peer = frame.peer
      this.changed(true, frame.peer)
    } else if (typeof frame.kept === 'string') {
      this.outbox.get(frame.kept)?.kept()
      this.outbox.delete(frame.kept)
    } else if (typeof frame.full === 'string') {
      this.outbox.get(frame.full)?.failed(new Error('full'))
      this.outbox.delete(frame.full)
    } else if (Number.isSafeInteger(frame.mail)) {
      await this.heard(frame.body)
      if (socket.readyState === WebSocket.OPEN) socket.send(JSON.stringify({ got: frame.mail }))
    }
  }
}
