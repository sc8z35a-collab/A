import { describe, expect, it } from 'vitest';
import { expandPromptMatrix, parseBulkPrompts, sanitizeLabels } from '../utils/promptMatrix';

describe('Prompt Matrix & Bulk Importer', () => {
  it('expands Cartesian product variations with commas and Japanese commas', () => {
    const res = expandPromptMatrix('A {cyberpunk, ukiyo-e} portrait of {a fox、an owl} at {dawn | dusk}');
    expect(res.truncated).toBe(false);
    expect(res.totalCombinations).toBe(8);
    expect(res.prompts).toHaveLength(8);
    expect(res.prompts[0]).toBe('A cyberpunk portrait of a fox at dawn');
    expect(res.prompts[7]).toBe('A ukiyo-e portrait of an owl at dusk');
  });

  it('respects maxCombinations safety cap', () => {
    const res = expandPromptMatrix('{1,2,3,4,5} {a,b,c,d,e}', 10);
    expect(res.truncated).toBe(true);
    expect(res.totalCombinations).toBe(25);
    expect(res.prompts).toHaveLength(10);
  });

  it('parses CSV with headers and per-item overrides', () => {
    const csv = [
      'title,prompt,aspect_ratio,image_size,mode',
      'Pavilion,"Cedar house, misty lake",16:9,8K,generate',
      'Compass,Brass astrolabe icon,1:1,4K,transparent',
    ].join('\n');

    const parsed = parseBulkPrompts(csv);
    expect(parsed).toHaveLength(2);
    expect(parsed[0]).toMatchObject({
      title: 'Pavilion',
      prompt: 'Cedar house, misty lake',
      aspectRatio: '16:9',
      imageSize: '8K',
      taskMode: 'generate',
    });
    expect(parsed[1].taskMode).toBe('transparent');
  });

  it('parses Gemini Batch API JSONL input format', () => {
    const jsonl = [
      JSON.stringify({ key: 'req-1', request: { contents: [{ parts: [{ text: 'First scene' }] }] } }),
      JSON.stringify({ key: 'req-2', request: { contents: [{ parts: [{ text: 'Second scene' }] }] } }),
    ].join('\n');

    const parsed = parseBulkPrompts(jsonl);
    expect(parsed).toHaveLength(2);
    expect(parsed[0]).toMatchObject({ title: 'req-1', prompt: 'First scene' });
    expect(parsed[1]).toMatchObject({ title: 'req-2', prompt: 'Second scene' });
  });

  it('parses plain lines with optional Title :: Prompt shorthand', () => {
    const text = '# comment line\nHero Shot :: Titanium cinema lens on volcanic rock\nMinimalist glass house';
    const parsed = parseBulkPrompts(text);
    expect(parsed).toHaveLength(2);
    expect(parsed[0]).toEqual({ title: 'Hero Shot', prompt: 'Titanium cinema lens on volcanic rock' });
    expect(parsed[1].prompt).toBe('Minimalist glass house');
  });

  it('sanitizes Interactions API custom labels', () => {
    const sanitized = sanitizeLabels([
      { key: 'Campaign Name!', value: 'Autumn 2026' },
      { key: '123invalid', value: 'skip' },
    ]);
    expect(sanitized).toEqual({ campaign_name_: 'autumn_2026' });
  });
});
