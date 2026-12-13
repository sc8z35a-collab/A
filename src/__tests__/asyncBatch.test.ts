import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  listAsyncBatchJobs,
  mergeBatchList,
  needsCheck,
  normalizeBatchRecord,
  submitAsyncBatchJob,
} from '../api/asyncBatchApi';
import { checkBatch } from '../api/batchMonitor';
import { DEFAULT_STUDIO_CONFIG } from '../constants';
import type { BatchQueueItem } from '../types';

vi.mock('../utils/imageUtils', () => ({
  generateId: () => 'id',
  measureImageDimensions: async () => ({ width: 16, height: 16 }),
}));

const name = 'batches/123';
const pending = { name, state: 'BATCH_STATE_PENDING', displayName: 'test', model: 'gemini-nano-banana-3' };
const success = { name, done: true, metadata: { state: 'BATCH_STATE_SUCCEEDED' } };
const response = { candidates: [{ content: { parts: [{ inlineData: { mimeType: 'image/png', data: 'aW1hZ2U=' } }] } }] };
const item: BatchQueueItem = {
  id: 'a', title: 'A', prompt: 'a tree', status: 'queued', index: 0, referenceIds: [],
  useGlobalReferences: true, overrides: {}, attempts: 0,
};
afterEach(() => vi.unstubAllGlobals());

describe('Gemini batch submission and recovery', () => {
  it('submits once, resumes from a completed list entry and commits the inline output once', async () => {
    const fetch = vi.fn()
      .mockResolvedValueOnce(Response.json(pending))
      .mockResolvedValueOnce(Response.json({
        ...success, metadata: { ...success.metadata, output: { inlinedResponses: {
          inlinedResponses: [{ metadata: { key: '001-a' }, response }],
        } } },
      }));
    vi.stubGlobal('fetch', fetch);
    const job = await submitAsyncBatchJob('key', '', DEFAULT_STUDIO_CONFIG, [item], []);
    expect(job.state).toBe('JOB_STATE_PENDING');
    expect(fetch.mock.calls[0][0]).toMatch(/:batchGenerateContent$/);
    const request = JSON.parse(fetch.mock.calls[0][1].body).batch.input_config.requests.requests;
    expect(request).toHaveLength(1);
    expect(request[0].request.contents[0].parts[0].text).toBe('a tree');
    const [synced] = mergeBatchList([job], [normalizeBatchRecord(success)]);
    expect(needsCheck(synced)).toBe(true);
    const save = vi.fn();
    const done = await checkBatch('key', synced, save);
    expect(done.importedToGallery).toBe(true);
    expect(save.mock.calls[0][0][0].imageSize).toBe(DEFAULT_STUDIO_CONFIG.imageSize);
    await checkBatch('key', done, save, true);
    expect(save).toHaveBeenCalledTimes(1);
    expect(fetch).toHaveBeenCalledTimes(2);
  });

  it('follows list page tokens to recover older jobs', async () => {
    const fetch = vi.fn()
      .mockResolvedValueOnce(Response.json({ operations: [pending], nextPageToken: 'a+b' }))
      .mockResolvedValueOnce(Response.json({ operations: [{ ...success, name: 'batches/old' }] }));
    vi.stubGlobal('fetch', fetch);
    const jobs = await listAsyncBatchJobs('key');
    expect(fetch.mock.calls[1][0]).toContain('pageToken=a%2Bb');
    expect(jobs.map(job => job.name)).toEqual([name, 'batches/old']);
    expect(needsCheck(mergeBatchList([], jobs)[1])).toBe(false);
  });

  it('stops polling an empty successful operation and retries with GET only', async () => {
    const fetch = vi.fn().mockImplementation(async () => Response.json(success));
    vi.stubGlobal('fetch', fetch);
    const save = vi.fn();
    let current = normalizeBatchRecord(success);
    for (let i = 0; i < 3; i++) current = await checkBatch('key', current, save);
    expect(current.errorMessage).toContain('結果');
    expect(needsCheck(current)).toBe(false);
    expect(save).not.toHaveBeenCalled();
    fetch.mockResolvedValueOnce(Response.json({ ...success, response: { inlinedResponses: [{ response }] } }));
    const recovered = await checkBatch('key', current, save, true);
    expect(recovered.importedToGallery).toBe(true);
    for (const [, init] of fetch.mock.calls) expect(init.method ?? 'GET').toBe('GET');
  });

  it('uses Files API and a single batch POST for a JSONL submission', async () => {
    const fetch = vi.fn()
      .mockResolvedValueOnce(new Response('', { headers: { 'x-goog-upload-url': 'https://example.invalid/session' } }))
      .mockResolvedValueOnce(Response.json({ file: { name: 'files/input' } }))
      .mockResolvedValueOnce(Response.json(pending));
    vi.stubGlobal('fetch', fetch);
    await submitAsyncBatchJob('key', 'upload', DEFAULT_STUDIO_CONFIG, [item], [], 'file');
    expect(fetch.mock.calls[0][1].headers['X-Goog-Upload-Command']).toBe('start');
    const upload = fetch.mock.calls[1][1];
    expect(upload.headers['X-Goog-Upload-Command']).toBe('upload, finalize');
    expect(JSON.parse(await upload.body.text()).key).toBe('001-a');
    expect(JSON.parse(fetch.mock.calls[2][1].body).batch.input_config.file_name).toBe('files/input');
    expect(fetch).toHaveBeenCalledTimes(3);
  });

  it('retains tracked jobs outside the page and never overwrites an import with stale status', () => {
    const imported = { ...pending, state: 'JOB_STATE_SUCCEEDED', importedToGallery: true };
    const older = { ...pending, name: 'batches/older' };
    expect(mergeBatchList([imported, older], [pending])).toEqual([imported, older]);
  });

  it('handles a transient failure, then reads a JSONL file with both successes and errors', async () => {
    const fetch = vi.fn()
      .mockResolvedValueOnce(Response.json({ error: { message: 'offline' } }, { status: 503 }))
      .mockResolvedValueOnce(Response.json({ ...success, response: { responsesFile: 'files/result' } }))
      .mockResolvedValueOnce(new Response([
        JSON.stringify({ key: 'good', response }),
        JSON.stringify({ key: 'bad', error: { message: 'rejected' } }),
        'malformed',
      ].join('\n')));
    vi.stubGlobal('fetch', fetch);
    const save = vi.fn();
    const offline = await checkBatch('key', pending, save);
    expect(needsCheck(offline)).toBe(true);
    expect(offline.errorMessage).toContain('offline');
    const done = await checkBatch('key', offline, save);
    expect(fetch.mock.calls[2][0]).toMatch(/files\/result:download\?alt=media$/);
    expect(done.importedToGallery).toBe(true);
    expect(done.errorMessage).toContain('rejected');
    expect(save.mock.calls[0][0]).toHaveLength(1);
  });

  it('never calls a failed, cancelled or expired operation successful', () => {
    expect(normalizeBatchRecord({ name, done: true, error: { message: 'invalid' } }).state).toBe('JOB_STATE_FAILED');
    for (const state of ['EXPIRED', 'CANCELLED', 'FAILED']) {
      const job = normalizeBatchRecord({ name, metadata: { state: 'BATCH_STATE_' + state }, done: true, error: {} });
      expect(job.state).toBe('JOB_STATE_' + state);
      expect(needsCheck(job)).toBe(false);
    }
    expect(() => normalizeBatchRecord({})).toThrow('ジョブID');
  });

  it('reports empty image output and allows manual recovery after a failed write', async () => {
    const fetch = vi.fn()
      .mockResolvedValueOnce(Response.json({ ...success, dest: { inlinedResponses: [
        { response: { promptFeedback: { blockReason: 'SAFETY' } } },
      ] } }))
      .mockImplementation(async () => Response.json({ ...success, response: { inlinedResponses: [{ response }] } }));
    vi.stubGlobal('fetch', fetch);
    const save = vi.fn().mockRejectedValueOnce(new Error('disk full')).mockResolvedValueOnce(undefined);
    const empty = await checkBatch('key', pending, save);
    expect(empty.errorMessage).toContain('SAFETY');
    expect(save).not.toHaveBeenCalled();
    expect(empty.importedToGallery).toBeFalsy();
    const failed = await checkBatch('key', empty, save, true);
    expect(failed.importedToGallery).toBeFalsy();
    expect(failed.errorMessage).toContain('保存失敗');
    const retried = await checkBatch('key', failed, save, true);
    expect(retried.importedToGallery).toBe(true);
    expect(save.mock.calls[0][0][0].id).toBe(save.mock.calls[1][0][0].id);
  });
});
