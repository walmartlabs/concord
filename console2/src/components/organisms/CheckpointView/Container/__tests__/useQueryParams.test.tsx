/*-
 * *****
 * Concord
 * -----
 * Copyright (C) 2017 - 2019 Walmart Inc.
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
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';

import useQueryParams from '../useQueryParams';

const filters = { 'meta.team': 'R&D + QA', 'meta.city': 'New York' };
const url = '/#/checkpoints?meta.team=R%26D+%2B+QA&meta.city=New+York';

function FilterView() {
    const { queryParams, replaceQueryParams } = useQueryParams();
    return (
        <>
            <output>{JSON.stringify(queryParams)}</output>
            <button onClick={() => replaceQueryParams({ ...filters, unused: '' })}>Apply</button>
        </>
    );
}

const current = () => JSON.parse(screen.getByRole('status').textContent);

afterEach(() => {
    cleanup();
    window.history.replaceState(null, '', '/');
});

test('restores spaces without changing encoded plus signs on page load', () => {
    window.history.replaceState(null, '', url);
    render(<FilterView />);
    expect(current()).toEqual(filters);
});

test('reapplying the same filters keeps state even without a hashchange event', () => {
    window.history.replaceState(null, '', url);
    render(<FilterView />);
    fireEvent.click(screen.getByText('Apply'));
    expect(window.location.hash).toBe(url.slice(1));
    expect(current()).toEqual(filters);
});

test('a hash change decodes spaces, percent escapes and literal plus signs once', () => {
    render(<FilterView />);
    fireEvent(
        window,
        new HashChangeEvent('hashchange', {
            oldURL: window.location.href,
            newURL: window.location.origin + '/#/checkpoints?meta.topic=C%2B%2B+100%25'
        })
    );
    expect(current()).toEqual({ 'meta.topic': 'C++ 100%' });
});

test('restores encoded filter names and legacy percent-encoded spaces', () => {
    window.history.replaceState(
        null,
        '',
        '/#/checkpoints?meta.team+name=New%20York&meta.tag=%252B'
    );
    render(<FilterView />);
    expect(current()).toEqual({ 'meta.team name': 'New York', 'meta.tag': '%2B' });
});

test('a malformed escape in a bookmarked filter does not prevent loading other filters', () => {
    window.history.replaceState(null, '', '/#/checkpoints?meta.%=100%25&meta.city=New+York');
    render(<FilterView />);
    expect(current()).toEqual({ 'meta.%': '100%', 'meta.city': 'New York' });
});
