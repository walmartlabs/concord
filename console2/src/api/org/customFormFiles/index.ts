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

import { ConcordKey, fetchJson, managedFetch, queryParams } from '../../common';
import { ResourceAccessEntry } from '../index';

export enum CustomFormFileVisibility {
    PUBLIC = 'PUBLIC',
    PRIVATE = 'PRIVATE',
}

export interface CustomFormFileEntry {
    path: string;
    contentType: string;
    size: number;
    visibility: CustomFormFileVisibility;
}

export interface CustomFormFileCapacity {
    size: number;
    maxSize: number;
    fileCount: number;
    maxFiles: number;
}

const collectionPath = (orgName: ConcordKey) =>
    `/api/v1/org/${encodeURIComponent(orgName)}/formfiles`;

const managementPath = (orgName: ConcordKey) =>
    `/api/v1/org/${encodeURIComponent(orgName)}/formfiles-management`;

const encodeFilePath = (path: string) =>
    path
        .split('/')
        .map((segment) => encodeURIComponent(segment))
        .join('/');

const filePath = (orgName: ConcordKey, path: string) =>
    `${collectionPath(orgName)}/${encodeFilePath(path)}`;

const fileManagementPath = (orgName: ConcordKey, operation: string, path: string) =>
    `${managementPath(orgName)}/${operation}/${encodeFilePath(path)}`;

export interface PaginatedCustomFormFiles {
    items: CustomFormFileEntry[];
    next: boolean;
}

export const list = async (
    orgName: ConcordKey,
    page: number,
    limit: number,
    filter?: string
): Promise<PaginatedCustomFormFiles> => {
    const data: CustomFormFileEntry[] = await fetchJson(
        `${collectionPath(orgName)}?${queryParams({
            offset: page * limit,
            limit: limit + 1,
            filter: filter || undefined,
        })}`
    );
    return { items: data.slice(0, limit), next: data.length > limit };
};

export const getCapacity = (orgName: ConcordKey): Promise<CustomFormFileCapacity> =>
    fetchJson(`${managementPath(orgName)}/capacity`);

// origin-relative URL, suitable for use in a custom form served by the same Concord instance
export const getFileUrl = (orgName: ConcordKey, path: string): string => filePath(orgName, path);

export const getFile = async (orgName: ConcordKey, path: string): Promise<Blob> => {
    const response = await managedFetch(filePath(orgName, path));
    return response.blob();
};

export const upload = (
    orgName: ConcordKey,
    path: string,
    file: File,
    visibility?: CustomFormFileVisibility
): Promise<Response> => {
    const formData = new FormData();
    formData.append('file', file);
    const query = queryParams({ visibility });
    return managedFetch(`${filePath(orgName, path)}${query ? `?${query}` : ''}`, {
        method: 'PUT',
        body: formData,
    });
};

export const deleteFile = (orgName: ConcordKey, path: string): Promise<Response> =>
    managedFetch(filePath(orgName, path), { method: 'DELETE' });

export const rename = (orgName: ConcordKey, path: string, newPath: string): Promise<Response> =>
    managedFetch(fileManagementPath(orgName, 'rename', path), {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ path: newPath }),
    });

export const updateVisibility = (
    orgName: ConcordKey,
    path: string,
    visibility: CustomFormFileVisibility
): Promise<Response> =>
    managedFetch(fileManagementPath(orgName, 'visibility', path), {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(visibility),
    });

export const getAccess = (orgName: ConcordKey, path: string): Promise<ResourceAccessEntry[]> =>
    fetchJson(fileManagementPath(orgName, 'access', path));

export const updateAccess = (
    orgName: ConcordKey,
    path: string,
    entries: ResourceAccessEntry[]
): Promise<Response> =>
    managedFetch(fileManagementPath(orgName, 'access-bulk', path), {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(entries),
    });

export const addAccess = (
    orgName: ConcordKey,
    path: string,
    entry: ResourceAccessEntry
): Promise<Response> =>
    managedFetch(fileManagementPath(orgName, 'access', path), {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(entry),
    });
