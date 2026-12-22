/*-
 * *****
 * Concord
 * -----
 * Copyright (C) 2017 - 2020 Walmart Inc.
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
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';

import { get, list, PaginatedUserEntries, UserEntry, UserType } from '../../../../api/user';
import FindUserField from '../index';

vi.mock('../../../../api/user', () => ({
    list: vi.fn(),
    get: vi.fn(),
    UserType: { LOCAL: 'LOCAL' }
}));

afterEach(() => {
    cleanup();
    vi.resetAllMocks();
});

function pendingSearch() {
    let resolve: (value: PaginatedUserEntries) => void;
    const promise = new Promise<PaginatedUserEntries>((done) => (resolve = done));
    vi.mocked(list).mockReturnValueOnce(promise);
    return async (name: string) => {
        await act(async () => {
            resolve({
                items: [{ id: name, name, displayName: name, type: UserType.LOCAL }],
                next: false
            });
        });
    };
}

test('a late response cannot replace the current search results', async () => {
    const first = pendingSearch();
    const second = pendingSearch();
    const onSelect = vi.fn();
    render(<FindUserField onSelect={onSelect} />);
    const input = screen.getByRole('textbox');
    fireEvent.focus(input);
    fireEvent.change(input, { target: { value: 'ann' } });
    fireEvent.change(input, { target: { value: 'anna' } });
    await second('Annabelle');
    await first('Annette');
    expect(screen.queryByText('Annette', { selector: '.title' })).toBeNull();
    fireEvent.click(screen.getByText('Annabelle', { selector: '.title' }));
    expect(onSelect).toHaveBeenCalledWith(expect.objectContaining({ id: 'Annabelle' }));
});

test('shortening the query below three characters discards pending results', async () => {
    const first = pendingSearch();
    render(<FindUserField />);
    const input = screen.getByRole('textbox');
    fireEvent.focus(input);
    fireEvent.change(input, { target: { value: 'ann' } });
    fireEvent.change(input, { target: { value: 'an' } });
    await first('Annette');
    expect(screen.queryByText('Annette', { selector: '.title' })).toBeNull();
});

test('a delayed default user cannot overwrite typed text', async () => {
    let resolve: (user: UserEntry) => void;
    vi.mocked(get).mockReturnValueOnce(new Promise<UserEntry>((done) => (resolve = done)));
    render(<FindUserField defaultUserId="original" />);
    const input = screen.getByRole('textbox') as HTMLInputElement;
    fireEvent.change(input, { target: { value: 'an' } });
    await act(async () => {
        resolve({ id: 'original', name: 'original', type: UserType.LOCAL });
    });
    expect(input.value).toBe('an');
    expect(list).not.toHaveBeenCalled();
});

test('a superseded error cannot end the next search or mark it as failed', async () => {
    let reject: (reason: Error) => void;
    vi.mocked(list).mockReturnValueOnce(new Promise((_, fail) => (reject = fail)));
    const second = pendingSearch();
    const { container } = render(<FindUserField />);
    const input = screen.getByRole('textbox');
    fireEvent.change(input, { target: { value: 'ann' } });
    fireEvent.change(input, { target: { value: 'anna' } });
    await act(async () => {
        reject(new Error('first search failed'));
    });
    expect(container.querySelector('.loading')).toBeTruthy();
    expect(container.querySelector('.error')).toBeNull();
    await second('Annabelle');
    expect(container.querySelector('.loading')).toBeNull();
});
