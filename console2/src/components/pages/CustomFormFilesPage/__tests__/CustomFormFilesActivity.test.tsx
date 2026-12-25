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

import * as React from 'react';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

const mocks = vi.hoisted(() => ({
    list: vi.fn(),
    getCapacity: vi.fn(),
    getFile: vi.fn(),
    getFileUrl: vi.fn(),
    copy: vi.fn(),
    upload: vi.fn(),
    deleteFile: vi.fn(),
    rename: vi.fn(),
    updateVisibility: vi.fn(),
    getAccess: vi.fn(),
    updateAccess: vi.fn(),
    addAccess: vi.fn(),
}));

vi.mock('../../../../api/org/customFormFiles', () => ({
    ...mocks,
    CustomFormFileVisibility: { PUBLIC: 'PUBLIC', PRIVATE: 'PRIVATE' },
}));

vi.mock('copy-to-clipboard', () => ({ default: mocks.copy }));

vi.mock('../../../organisms', () => ({
    RequestErrorActivity: () => <div>Operation failed</div>,
}));

vi.mock('../CustomFormFileTeamAccessActivity', () => ({
    default: ({ path }: { path: string }) => <div>Team access editor for {path}</div>,
}));

import CustomFormFilesActivity from '../CustomFormFilesActivity';

const files = [
    {
        path: 'forms/testForm/index.html',
        contentType: 'text/html',
        size: 1024,
        visibility: 'PRIVATE',
    },
];

let filesForRender = files;

const renderActivity = () =>
    render(
        <MemoryRouter>
            <CustomFormFilesActivity orgName="test-org" forceRefresh={false} />
        </MemoryRouter>
    );

afterEach(cleanup);

beforeEach(() => {
    vi.clearAllMocks();
    filesForRender = files;
    mocks.list.mockImplementation(async (_org, page, limit) => ({
        items: filesForRender.slice(page * limit, (page + 1) * limit),
        next: filesForRender.length > (page + 1) * limit,
    }));
    mocks.getCapacity.mockResolvedValue({
        size: 12,
        maxSize: 5 * 1024 * 1024,
        fileCount: 3,
        maxFiles: 100,
    });
    mocks.getFileUrl.mockImplementation(
        (org: string, path: string) => `/api/v1/org/${org}/formfiles/${path}`
    );
    mocks.upload.mockResolvedValue(new Response());
    mocks.updateVisibility.mockResolvedValue(new Response());
    mocks.updateAccess.mockResolvedValue(new Response());
    mocks.rename.mockResolvedValue(new Response());
});

test('links to the new file view instead of showing upload controls', () => {
    renderActivity();
    expect(screen.getByRole('button', { name: 'New File' }).getAttribute('href')).toBe(
        '/org/test-org/formfiles/_new'
    );
    expect(screen.queryByText('Upload')).toBeNull();
});

test('copies the file URL', async () => {
    renderActivity();
    fireEvent.click(await screen.findByTitle('Copy URL path'));
    expect(mocks.copy).toHaveBeenCalledWith(
        '/api/v1/org/test-org/formfiles/forms/testForm/index.html'
    );
});

test('paginates files, resets on page size changes and clamps after deletion', async () => {
    filesForRender = Array.from({ length: 101 }, (_, i) => ({
        ...files[0],
        path: `file-${i}`,
    }));
    const { rerender } = renderActivity();
    expect(await screen.findByText('file-0')).toBeTruthy();
    expect(screen.queryByText('file-50')).toBeNull();
    expect(
        (screen.getByRole('button', { name: 'Previous page' }) as HTMLButtonElement).disabled
    ).toBe(true);

    fireEvent.click(screen.getByRole('button', { name: 'Next page' }));
    expect(await screen.findByText('file-50')).toBeTruthy();
    expect(mocks.list).toHaveBeenLastCalledWith('test-org', 1, 50, '');
    fireEvent.click(screen.getByRole('button', { name: 'Next page' }));
    expect(await screen.findByText('file-100')).toBeTruthy();
    expect((screen.getByRole('button', { name: 'Next page' }) as HTMLButtonElement).disabled).toBe(
        true
    );

    filesForRender = filesForRender.slice(0, 50);
    rerender(
        <MemoryRouter>
            <CustomFormFilesActivity orgName="test-org" forceRefresh={true} />
        </MemoryRouter>
    );
    await waitFor(() =>
        expect(mocks.list.mock.calls.map((c) => c.slice(1))).toContainEqual([0, 50, ''])
    );
    await waitFor(() => expect(screen.getByText('file-0')).toBeTruthy());
    expect(mocks.list).toHaveBeenCalledWith('test-org', 1, 50, '');
    expect(mocks.list).toHaveBeenLastCalledWith('test-org', 0, 50, '');
    expect(
        (screen.getByRole('button', { name: 'Previous page' }) as HTMLButtonElement).disabled
    ).toBe(true);

    filesForRender = Array.from({ length: 101 }, (_, i) => ({ ...files[0], path: `file-${i}` }));
    rerender(
        <MemoryRouter>
            <CustomFormFilesActivity orgName="test-org" forceRefresh={false} />
        </MemoryRouter>
    );
    await waitFor(() =>
        expect(
            (screen.getByRole('button', { name: 'Next page' }) as HTMLButtonElement).disabled
        ).toBe(false)
    );
    fireEvent.click(screen.getByRole('button', { name: 'Next page' }));
    await screen.findByText('file-50');
    fireEvent.click(screen.getAllByRole('listbox')[0]);
    fireEvent.click(screen.getByRole('option', { name: '100' }));
    expect(await screen.findByText('file-0')).toBeTruthy();
    expect(mocks.list).toHaveBeenLastCalledWith('test-org', 0, 100, '');
    expect(screen.getByText('file-99')).toBeTruthy();
    expect(screen.queryByText('file-100')).toBeNull();
}, 15000);

test('does not display stale rows or advance again while loading another page', async () => {
    let resolvePage: (value: { items: typeof files; next: boolean }) => void = () => {};
    mocks.list.mockImplementation((_org, page) =>
        page === 0
            ? Promise.resolve({ items: files, next: true })
            : new Promise((resolve) => {
                  resolvePage = resolve;
              })
    );
    renderActivity();
    await screen.findByText('forms/testForm/index.html');
    fireEvent.click(screen.getByRole('button', { name: 'Next page' }));
    await waitFor(() => expect(mocks.list).toHaveBeenLastCalledWith('test-org', 1, 50, ''));
    expect(screen.queryByText('forms/testForm/index.html')).toBeNull();
    expect((screen.getByRole('button', { name: 'Next page' }) as HTMLButtonElement).disabled).toBe(
        true
    );
    resolvePage({ items: [{ ...files[0], path: 'next.html' }], next: false });
    expect(await screen.findByText('next.html')).toBeTruthy();
});

test('asks before making a file public and uses a single visibility request', async () => {
    renderActivity();

    await screen.findByText('forms/testForm/index.html');
    fireEvent.click(screen.getAllByRole('listbox')[1]);
    fireEvent.click(screen.getByRole('option', { name: 'Public' }));

    expect(screen.getByText(/will clear all of its team access rules/)).toBeTruthy();
    expect(mocks.updateAccess).not.toHaveBeenCalled();
    expect(mocks.updateVisibility).not.toHaveBeenCalled();

    fireEvent.click(screen.getByRole('button', { name: 'Make Public' }));

    await waitFor(() => {
        expect(mocks.updateVisibility).toHaveBeenCalledWith(
            'test-org',
            'forms/testForm/index.html',
            'PUBLIC'
        );
    });
    expect(mocks.updateAccess).not.toHaveBeenCalled();
});

test('does not change visibility or access rules when making a file public is cancelled', async () => {
    renderActivity();

    await screen.findByText('forms/testForm/index.html');
    fireEvent.click(screen.getAllByRole('listbox')[1]);
    fireEvent.click(screen.getByRole('option', { name: 'Public' }));
    fireEvent.click(screen.getByRole('button', { name: 'Cancel' }));

    expect(mocks.updateAccess).not.toHaveBeenCalled();
    expect(mocks.updateVisibility).not.toHaveBeenCalled();
});

test('reports a failed public transition without separately modifying team access', async () => {
    mocks.updateVisibility.mockRejectedValue(new Error('failed'));
    renderActivity();
    await screen.findByText('forms/testForm/index.html');
    fireEvent.click(screen.getAllByRole('listbox')[1]);
    fireEvent.click(screen.getByRole('option', { name: 'Public' }));
    fireEvent.click(screen.getByRole('button', { name: 'Make Public' }));
    expect(await screen.findByText('Operation failed')).toBeTruthy();
    expect(mocks.updateVisibility).toHaveBeenCalledTimes(1);
    expect(mocks.updateAccess).not.toHaveBeenCalled();
});

test('opens the team access editor for a file', async () => {
    renderActivity();

    await screen.findByText('forms/testForm/index.html');

    const manageAccessButton = screen.getByTitle('Manage team access') as HTMLButtonElement;
    expect(manageAccessButton.disabled).toBe(false);
    expect(manageAccessButton.className).toContain('blue');
    expect(
        screen.getByTitle('Rename').compareDocumentPosition(manageAccessButton) &
            Node.DOCUMENT_POSITION_FOLLOWING
    ).toBeTruthy();

    fireEvent.click(manageAccessButton);
    expect(screen.getByText('Team access editor for forms/testForm/index.html')).toBeTruthy();
});

test('disables team access management for public files', async () => {
    filesForRender = [{ ...files[0], visibility: 'PUBLIC' }];
    renderActivity();

    expect(((await screen.findByTitle('Manage team access')) as HTMLButtonElement).disabled).toBe(
        true
    );
});

test('formats file metadata', async () => {
    renderActivity();

    await screen.findByText('forms/testForm/index.html');
    const pathCell = screen.getByText('forms/testForm/index.html').closest('td');
    const contentTypeCell = screen.getByText('text/html').closest('td');
    const sizeCell = screen.getByText('1.0 KB').closest('td');

    expect(pathCell?.style.fontFamily).toBe('monospace');
    expect(contentTypeCell?.style.fontFamily).toBe('monospace');
    expect(sizeCell?.style.whiteSpace).toBe('nowrap');
});

test('renames a custom form file', async () => {
    renderActivity();
    fireEvent.click(await screen.findByTitle('Rename'));

    const textboxes = screen.getAllByRole('textbox');
    fireEvent.change(textboxes[textboxes.length - 1], {
        target: { value: 'forms/testForm/main.html' },
    });
    fireEvent.click(screen.getByText('Rename', { selector: '.ui.primary.button' }));

    await waitFor(() => {
        expect(mocks.rename).toHaveBeenCalledWith(
            'test-org',
            'forms/testForm/index.html',
            'forms/testForm/main.html'
        );
    });
});

test('debounces the filter input into a single request and resets to the first page', async () => {
    filesForRender = Array.from({ length: 101 }, (_, i) => ({ ...files[0], path: `file-${i}` }));
    renderActivity();
    expect(await screen.findByText('file-0')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Next page' }));
    expect(await screen.findByText('file-50')).toBeTruthy();
    mocks.list.mockClear();

    const input = screen.getByLabelText('Filter files');
    for (const value of ['f', 'fi', 'file-1']) {
        fireEvent.change(input, { target: { value } });
    }
    expect((input as HTMLInputElement).value).toBe('file-1');
    expect(mocks.list).not.toHaveBeenCalled();

    await waitFor(() => expect(mocks.list).toHaveBeenCalledWith('test-org', 0, 50, 'file-1'));
    expect(mocks.list.mock.calls.every((c) => c[3] === 'file-1')).toBe(true);
});
