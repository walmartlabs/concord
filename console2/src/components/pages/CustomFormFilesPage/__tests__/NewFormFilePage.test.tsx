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
import { MemoryRouter, Route, Routes } from 'react-router';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

const mocks = vi.hoisted(() => ({ upload: vi.fn() }));
vi.mock('../../../../api/org/customFormFiles', () => ({ upload: mocks.upload }));
vi.mock('../../../../App', () => ({ LoadingState: React.createContext(false) }));
vi.mock('../../../molecules', () => ({
    MainToolbar: ({ breadcrumbs }: { breadcrumbs: React.ReactNode }) => <div>{breadcrumbs}</div>,
}));
vi.mock('../../../organisms', () => ({
    RequestErrorActivity: () => <div>Upload failed</div>,
}));

import NewFormFilePage from '../NewFormFilePage';

const renderPage = () =>
    render(
        <MemoryRouter initialEntries={['/org/test-org/formfiles/_new']}>
            <Routes>
                <Route path="/org/:orgName/formfiles/_new" element={<NewFormFilePage />} />
                <Route path="/org/:orgName/formfiles" element={<div>File list</div>} />
            </Routes>
        </MemoryRouter>
    );

afterEach(cleanup);
beforeEach(() => {
    vi.clearAllMocks();
    mocks.upload.mockResolvedValue(new Response());
});

test('uploads to an editable path and returns to the list', async () => {
    renderPage();
    const file = new File(['markup'], 'index.html', { type: 'text/html' });
    const uploadButton = screen.getByRole('button', { name: 'Upload' }) as HTMLButtonElement;
    expect(uploadButton.disabled).toBe(true);
    fireEvent.change(screen.getByLabelText('File'), { target: { files: [file] } });
    expect((screen.getByLabelText('Path') as HTMLInputElement).value).toBe('index.html');
    fireEvent.change(screen.getByLabelText('Path'), {
        target: { value: ' forms/test/main.html ' },
    });
    fireEvent.click(uploadButton);
    await waitFor(() =>
        expect(mocks.upload).toHaveBeenCalledWith('test-org', 'forms/test/main.html', file)
    );
    expect(await screen.findByText('File list')).toBeTruthy();
});

test('shows upload errors without leaving the form', async () => {
    mocks.upload.mockRejectedValue(new Error('failed'));
    renderPage();
    fireEvent.change(screen.getByLabelText('File'), { target: { files: [new File(['x'], 'x')] } });
    fireEvent.click(screen.getByRole('button', { name: 'Upload' }));
    expect(await screen.findByText('Upload failed')).toBeTruthy();
    expect(screen.queryByText('File list')).toBeNull();
});

test('cancels without uploading', async () => {
    renderPage();
    fireEvent.click(screen.getByRole('button', { name: 'Cancel' }));
    expect(await screen.findByText('File list')).toBeTruthy();
    expect(mocks.upload).not.toHaveBeenCalled();
});
