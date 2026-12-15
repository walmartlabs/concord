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

const mocks = vi.hoisted(() => ({ fetchJson: vi.fn(), managedFetch: vi.fn() }));
vi.mock('../../../common', async (importOriginal) => ({
    ...(await importOriginal<typeof import('../../../common')>()),
    fetchJson: mocks.fetchJson,
    managedFetch: mocks.managedFetch,
}));

import { ResourceAccessLevel } from '../../index';
import {
    addAccess,
    CustomFormFileVisibility,
    deleteFile,
    getAccess,
    getCapacity,
    getFileUrl,
    rename,
    updateAccess,
    updateVisibility,
    upload,
} from '../index';

beforeEach(() => vi.resetAllMocks());

test('keeps content URLs separate from management routes and encodes each path segment', () => {
    const org = 'my org';
    const path = 'folder space/access/bulk';
    const fileUrl = '/api/v1/org/my%20org/formfiles/folder%20space/access/bulk';
    const managementUrl = '/api/v1/org/my%20org/formfiles-management';
    const entry = { teamId: 'id', teamName: 'team', level: ResourceAccessLevel.READER };

    expect(getFileUrl(org, path)).toBe(fileUrl);
    upload(org, path, new File(['content'], 'file.txt'));
    expect(mocks.managedFetch).toHaveBeenLastCalledWith(fileUrl, expect.objectContaining({ method: 'PUT' }));
    deleteFile(org, path);
    expect(mocks.managedFetch).toHaveBeenLastCalledWith(fileUrl, { method: 'DELETE' });
    getCapacity(org);
    expect(mocks.fetchJson).toHaveBeenLastCalledWith(`${managementUrl}/capacity`);
    getAccess(org, path);
    expect(mocks.fetchJson).toHaveBeenLastCalledWith(`${managementUrl}/access/folder%20space/access/bulk`);
    rename(org, path, 'new');
    expect(mocks.managedFetch).toHaveBeenLastCalledWith(
        `${managementUrl}/rename/folder%20space/access/bulk`,
        expect.objectContaining({ method: 'POST' })
    );
    updateVisibility(org, path, CustomFormFileVisibility.PUBLIC);
    expect(mocks.managedFetch).toHaveBeenLastCalledWith(
        `${managementUrl}/visibility/folder%20space/access/bulk`,
        expect.objectContaining({ method: 'POST' })
    );
    addAccess(org, path, entry);
    expect(mocks.managedFetch).toHaveBeenLastCalledWith(
        `${managementUrl}/access/folder%20space/access/bulk`,
        expect.objectContaining({ method: 'POST' })
    );
    updateAccess(org, path, [entry]);
    expect(mocks.managedFetch).toHaveBeenLastCalledWith(
        `${managementUrl}/access-bulk/folder%20space/access/bulk`,
        expect.objectContaining({ method: 'POST' })
    );
});
