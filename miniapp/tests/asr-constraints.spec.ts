import { describe, it, expect, vi } from 'vitest'
import {
  ASR_CONSTRAINTS,
  validateAsrRecording,
  resolveRecordingStrategy,
  getUnsupportedRecordingNotice,
  uploadAsrAudio,
  type AsrRecordingMeta
} from '../src/services/asr'

function validMeta(overrides: Partial<AsrRecordingMeta> = {}): AsrRecordingMeta {
  return {
    sampleRate: 16000,
    numberOfChannels: 1,
    bitDepth: 16,
    format: 'wav',
    durationMs: 5000,
    fileSizeBytes: 128000,
    ...overrides
  }
}

describe('ASR constraints validation', () => {
  it('accepts compliant 16k/mono/16bit WAV', () => {
    const r = validateAsrRecording(validMeta())
    expect(r.ok).toBe(true)
    expect(r.code).toBe('OK')
    expect(r.message).toBe('')
  })

  it('rejects non-16k sample rate with Chinese prompt', () => {
    const r = validateAsrRecording(validMeta({ sampleRate: 44100 }))
    expect(r.ok).toBe(false)
    expect(r.code).toBe('INVALID_SAMPLE_RATE')
    expect(r.message).toContain('16kHz')
  })

  it('rejects non-mono channel with Chinese prompt', () => {
    const r = validateAsrRecording(validMeta({ numberOfChannels: 2 }))
    expect(r.ok).toBe(false)
    expect(r.code).toBe('INVALID_CHANNELS')
    expect(r.message).toContain('单声道')
  })

  it('rejects non-16bit WAV with Chinese prompt', () => {
    const r = validateAsrRecording(validMeta({ bitDepth: 8 }))
    expect(r.ok).toBe(false)
    expect(r.code).toBe('INVALID_BIT_DEPTH')
    expect(r.message).toContain('16bit')
  })

  it('rejects duration shorter than minimum with Chinese prompt', () => {
    const r = validateAsrRecording(validMeta({ durationMs: 500 }))
    expect(r.ok).toBe(false)
    expect(r.code).toBe('DURATION_TOO_SHORT')
    expect(r.message).toContain('1 秒')
  })

  it('rejects duration longer than maximum with Chinese prompt', () => {
    const r = validateAsrRecording(validMeta({ durationMs: ASR_CONSTRAINTS.maxDurationMs + 1 }))
    expect(r.ok).toBe(false)
    expect(r.code).toBe('DURATION_TOO_LONG')
    expect(r.message).toContain('60 秒')
  })

  it('rejects oversized file with Chinese prompt', () => {
    const r = validateAsrRecording(validMeta({ fileSizeBytes: ASR_CONSTRAINTS.maxFileSizeBytes + 1 }))
    expect(r.ok).toBe(false)
    expect(r.code).toBe('FILE_TOO_LARGE')
    expect(r.message).toContain('2MB')
  })

  it('rejects illegal format with Chinese prompt', () => {
    const r = validateAsrRecording(validMeta({ format: 'webm' as any }))
    expect(r.ok).toBe(false)
    expect(r.code).toBe('INVALID_FORMAT')
    expect(r.message).toContain('格式不支持')
  })

  it('allows whitelisted degraded format when metadata is otherwise compliant', () => {
    const r = validateAsrRecording(validMeta({ format: 'mp3', bitDepth: undefined, degraded: true }))
    expect(r.ok).toBe(true)
    expect(r.code).toBe('OK')
  })

  it('rejects degraded format when non-whitelisted', () => {
    const r = validateAsrRecording(validMeta({ format: 'm4a', bitDepth: undefined, degraded: true }))
    expect(r.ok).toBe(false)
    expect(r.code).toBe('INVALID_FORMAT')
  })
})

describe('D-M4-4 recording strategy (controlled degradation)', () => {
  it('prefers WAV when supported or unknown', () => {
    expect(resolveRecordingStrategy({ wav: true })).toEqual({ format: 'wav', degraded: false, notice: '' })
    expect(resolveRecordingStrategy({})).toEqual({ format: 'wav', degraded: false, notice: '' })
  })

  it('falls back to whitelisted format when WAV unsupported', () => {
    const s = resolveRecordingStrategy({ wav: false, mp3: true })
    expect(s).not.toBeNull()
    expect(s?.format).toBe('mp3')
    expect(s?.degraded).toBe(true)
    expect(s?.notice).toContain('降级')
    expect(s?.notice).toContain('文字输入')
  })

  it('returns null when no whitelisted format is supported', () => {
    expect(resolveRecordingStrategy({ wav: false, mp3: false, aac: false, pcm: false })).toBeNull()
    expect(getUnsupportedRecordingNotice()).toContain('切换文字输入')
  })
})

describe('uploadAsrAudio temp-file cleanup', () => {
  it('deletes temp file after successful upload', async () => {
    const removeTempFile = vi.fn().mockResolvedValue(undefined)
    const uploadFile = vi.fn((opts: any) => {
      opts.success({ statusCode: 200, data: JSON.stringify({ code: 200, data: { text: '你好世界', sessionId: 's1' } }) })
    })

    const result = await uploadAsrAudio('wxfile://tmp/a.wav', validMeta(), { sessionId: 99 }, {
      uploadFile: uploadFile as any,
      removeTempFile,
      baseUrl: 'https://example.test',
      getAccessToken: () => 'token-1'
    })

    expect(result.text).toBe('你好世界')
    expect(uploadFile).toHaveBeenCalledTimes(1)
    const call = uploadFile.mock.calls[0][0]
    expect(call.url).toBe('https://example.test/knows/asr/recognize')
    expect(call.name).toBe('file')
    expect(call.formData.sessionId).toBe('99')
    expect(call.header.Authorization).toBe('Bearer token-1')
    expect(removeTempFile).toHaveBeenCalledTimes(1)
    expect(removeTempFile).toHaveBeenCalledWith('wxfile://tmp/a.wav')
  })

  it('deletes temp file after failed upload (network error)', async () => {
    const removeTempFile = vi.fn().mockResolvedValue(undefined)
    const uploadFile = vi.fn((opts: any) => {
      opts.fail({ errMsg: 'uploadFile:fail timeout' })
    })

    await expect(
      uploadAsrAudio('wxfile://tmp/b.wav', validMeta(), {}, { uploadFile: uploadFile as any, removeTempFile })
    ).rejects.toMatchObject({ code: 'NETWORK_ERROR' })

    expect(removeTempFile).toHaveBeenCalledTimes(1)
    expect(removeTempFile).toHaveBeenCalledWith('wxfile://tmp/b.wav')
  })

  it('deletes temp file after failed upload (server error response)', async () => {
    const removeTempFile = vi.fn().mockResolvedValue(undefined)
    const uploadFile = vi.fn((opts: any) => {
      opts.success({ statusCode: 500, data: JSON.stringify({ code: 500, msg: '语音识别失败，请重试或改用文字输入' }) })
    })

    await expect(
      uploadAsrAudio('wxfile://tmp/c.wav', validMeta(), {}, { uploadFile: uploadFile as any, removeTempFile })
    ).rejects.toMatchObject({ code: '500', message: '语音识别失败，请重试或改用文字输入' })

    expect(removeTempFile).toHaveBeenCalledTimes(1)
    expect(removeTempFile).toHaveBeenCalledWith('wxfile://tmp/c.wav')
  })

  it('deletes temp file even when pre-validation fails (no upload attempted)', async () => {
    const removeTempFile = vi.fn().mockResolvedValue(undefined)
    const uploadFile = vi.fn()

    await expect(
      uploadAsrAudio('wxfile://tmp/bad.wav', validMeta({ sampleRate: 8000 }), {}, { uploadFile: uploadFile as any, removeTempFile })
    ).rejects.toMatchObject({ code: 'ASR_INVALID_SAMPLE_RATE' })

    expect(uploadFile).not.toHaveBeenCalled()
    expect(removeTempFile).toHaveBeenCalledTimes(1)
    expect(removeTempFile).toHaveBeenCalledWith('wxfile://tmp/bad.wav')
  })
})
