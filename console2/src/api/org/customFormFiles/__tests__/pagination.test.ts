/*-
 * *****
 * Concord
 * -----
 * Copyright (C) 2017 - 2026 Walmart Inc.
 * -----
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 * =====
 */

import { beforeEach, expect, test, vi } from 'vitest';

const mocks = vi.hoisted(() => ({ fetchJson: vi.fn() }));
vi.mock('../../../common', async (importOriginal) => ({
    ...(await importOriginal<typeof import('../../../common')>()),
    fetchJson: mocks.fetchJson,
}));

import { list } from '../index';

beforeEach(() => vi.resetAllMocks());

test('requests one extra row at the correct offset and detects the next page', async () => {
    const files = Array.from({ length: 3 }, (_, i) => ({ path: `file-${i}` }));
    mocks.fetchJson.mockResolvedValue(files);
    expect(await list('my org', 2, 2)).toEqual({ items: files.slice(0, 2), next: true });
    const url = mocks.fetchJson.mock.calls[0][0] as string;
    expect(url.split('?')[0]).toBe('/api/v1/org/my%20org/formfiles');
    expect(new URLSearchParams(url.split('?')[1]).get('offset')).toBe('4');
    expect(new URLSearchParams(url.split('?')[1]).get('limit')).toBe('3');
});

test('recognizes an exact last page and an empty page', async () => {
    mocks.fetchJson.mockResolvedValueOnce([{ path: 'a' }, { path: 'b' }]).mockResolvedValueOnce([]);
    expect(await list('org', 0, 2)).toEqual({ items: [{ path: 'a' }, { path: 'b' }], next: false });
    expect(await list('org', 1, 2)).toEqual({ items: [], next: false });
});

test('sends a non-empty filter and omits an empty one', async () => {
    mocks.fetchJson.mockResolvedValue([]);
    await list('org', 0, 2, 'logo');
    await list('org', 0, 2, '');
    const first = new URLSearchParams((mocks.fetchJson.mock.calls[0][0] as string).split('?')[1]);
    const second = new URLSearchParams((mocks.fetchJson.mock.calls[1][0] as string).split('?')[1]);
    expect(first.get('filter')).toBe('logo');
    expect(second.has('filter')).toBe(false);
});
