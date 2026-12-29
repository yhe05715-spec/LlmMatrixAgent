// The output stays silent. Copy the input because Web Audio reuses its buffers.
class VoiceCapture extends AudioWorkletProcessor {
  process(inputs) {
    const samples = inputs[0]?.[0]
    if (samples) {
      const copy = samples.slice()
      this.port.postMessage(copy, [copy.buffer])
    }
    return true
  }
}
registerProcessor('voice-capture', VoiceCapture)
