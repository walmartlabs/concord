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

import copyToClipboard from 'copy-to-clipboard';
import * as React from 'react';
import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router';
import {
    Button,
    Confirm,
    Dropdown,
    Form,
    Icon,
    Input,
    Loader,
    Menu,
    Modal,
    Progress,
    Table,
} from 'semantic-ui-react';
import { ConcordKey, RequestError } from '../../../api/common';
import {
    CustomFormFileCapacity,
    CustomFormFileEntry,
    CustomFormFileVisibility,
    deleteFile as apiDeleteFile,
    getCapacity as apiGetCapacity,
    getFile as apiGetFile,
    list as apiList,
    getFileUrl,
    rename as apiRename,
    updateVisibility as apiUpdateVisibility,
} from '../../../api/org/customFormFiles';
import { useApi } from '../../../hooks/useApi';
import { RequestErrorActivity } from '../../organisms';
import { PaginationToolBar } from '../../molecules';
import { usePagination } from '../../molecules/PaginationToolBar/usePagination';
import CustomFormFileTeamAccessActivity from './CustomFormFileTeamAccessActivity';

interface Props {
    orgName: ConcordKey;
    forceRefresh: any;
}

const FILTER_DEBOUNCE_MS = 1000;

const formatBytes = (size?: number) => {
    if (size === undefined || size === null) {
        return '—';
    }
    if (size < 1024) {
        return `${size} B`;
    }
    const units = ['KB', 'MB', 'GB', 'TB'];
    let value = size / 1024;
    let unit = 0;
    while (value >= 1024 && unit < units.length - 1) {
        value /= 1024;
        unit++;
    }
    return `${value.toFixed(1)} ${units[unit]}`;
};

const UsageMeter = ({ label, text, percent }: { label: string; text: string; percent: number }) => (
    <div
        style={{
            display: 'flex',
            alignItems: 'center',
            gap: '1em',
            marginBottom: '0.5em',
        }}
    >
        <strong style={{ width: '8em' }}>{label}</strong>
        <span style={{ width: '10em' }}>{text}</span>
        <Progress
            percent={percent}
            size="tiny"
            error={percent >= 100}
            warning={percent >= 90 && percent < 100}
            style={{ flex: 1, margin: 0 }}
        />
    </div>
);

const CustomFormFilesActivity = ({ orgName, forceRefresh }: Props) => {
    const [refresh, setRefresh] = useState(false);
    const [operationError, setOperationError] = useState<RequestError>();
    const [busy, setBusy] = useState(false);
    const [selectedFile, setSelectedFile] = useState<CustomFormFileEntry>();
    const [renamePath, setRenamePath] = useState('');
    const [copiedPath, setCopiedPath] = useState<string>();
    const [renaming, setRenaming] = useState(false);
    const [deletingFile, setDeletingFile] = useState<CustomFormFileEntry>();
    const [makingPublicFile, setMakingPublicFile] = useState<CustomFormFileEntry>();
    const [accessFile, setAccessFile] = useState<CustomFormFileEntry>();
    const {
        paginationFilter,
        handleLimitChange,
        handleNext,
        handlePrev,
        handleFirst,
        resetOffset,
    } = usePagination();

    const [filterInput, setFilterInput] = useState('');
    const [filter, setFilter] = useState('');
    useEffect(() => {
        const trimmed = filterInput.trim();
        if (trimmed === filter) {
            return;
        }
        const timer = setTimeout(() => {
            setFilter(trimmed);
            resetOffset(0);
        }, FILTER_DEBOUNCE_MS);
        return () => clearTimeout(timer);
    }, [filterInput, filter, resetOffset]);

    const limit = paginationFilter.limit ?? 50;
    const page = paginationFilter.offset ?? 0;
    const fetchFiles = useCallback(
        async () => ({
            ...(await apiList(orgName, page, limit, filter)),
            orgName,
            page,
            limit,
            filter,
        }),
        [orgName, page, limit, filter]
    );
    const filesApi = useApi(fetchFiles, {
        fetchOnMount: true,
        forceRequest: `${forceRefresh}-${refresh}`,
    });

    const fetchCapacity = useCallback(() => apiGetCapacity(orgName), [orgName]);
    const capacityApi = useApi<CustomFormFileCapacity>(fetchCapacity, {
        fetchOnMount: true,
        forceRequest: `${forceRefresh}-${refresh}`,
    });

    const reload = useCallback(() => {
        setRefresh((value) => !value);
    }, []);

    const runOperation = useCallback(
        async (operation: () => Promise<unknown>) => {
            setBusy(true);
            setOperationError(undefined);
            try {
                await operation();
                reload();
                return true;
            } catch (error) {
                setOperationError(error as RequestError);
                return false;
            } finally {
                setBusy(false);
            }
        },
        [reload]
    );

    const openFile = useCallback(
        async (path: string) => {
            const popup = window.open('', '_blank');
            try {
                const blob = await apiGetFile(orgName, path);
                const url = URL.createObjectURL(blob);
                if (popup) {
                    popup.location.href = url;
                } else {
                    const link = document.createElement('a');
                    link.href = url;
                    link.download = path.split('/').pop() || path;
                    link.click();
                }
                window.setTimeout(() => URL.revokeObjectURL(url), 60000);
            } catch (error) {
                popup?.close();
                setOperationError(error as RequestError);
            }
        },
        [orgName]
    );

    const downloadFile = useCallback(
        async (path: string) => {
            try {
                const blob = await apiGetFile(orgName, path);
                const url = URL.createObjectURL(blob);
                const link = document.createElement('a');
                link.href = url;
                link.download = path.split('/').pop() || path;
                link.click();
                window.setTimeout(() => URL.revokeObjectURL(url), 60000);
            } catch (error) {
                setOperationError(error as RequestError);
            }
        },
        [orgName]
    );

    const handleRename = useCallback(async () => {
        if (!selectedFile || !renamePath.trim()) {
            return;
        }
        if (await runOperation(() => apiRename(orgName, selectedFile.path, renamePath.trim()))) {
            setRenaming(false);
            setSelectedFile(undefined);
        }
    }, [orgName, renamePath, runOperation, selectedFile]);

    const handleVisibilityChange = useCallback(
        (file: CustomFormFileEntry, visibility: CustomFormFileVisibility) => {
            if (visibility === file.visibility) {
                return;
            }
            if (visibility === CustomFormFileVisibility.PUBLIC) {
                setMakingPublicFile(file);
                return;
            }
            runOperation(() => apiUpdateVisibility(orgName, file.path, visibility));
        },
        [orgName, runOperation]
    );

    const confirmMakePublic = useCallback(async () => {
        const file = makingPublicFile;
        setMakingPublicFile(undefined);
        if (!file) {
            return;
        }
        await runOperation(() => apiUpdateVisibility(orgName, file.path, CustomFormFileVisibility.PUBLIC));
    }, [makingPublicFile, orgName, runOperation]);

    const capacity = capacityApi.data;
    const currentPage =
        filesApi.data?.orgName === orgName &&
        filesApi.data.page === page &&
        filesApi.data.limit === limit &&
        filesApi.data.filter === filter
            ? filesApi.data
            : undefined;
    useEffect(() => {
        if (
            currentPage &&
            !filesApi.isLoading &&
            !filesApi.error &&
            currentPage.items.length === 0 &&
            page > 0
        ) {
            resetOffset(page - 1);
        }
    }, [currentPage, filesApi.isLoading, filesApi.error, page, resetOffset]);
    const percentOf = (used?: number, max?: number) =>
        max && max > 0 ? Math.min(100, Math.round(((used || 0) / max) * 100)) : 0;
    const sizePercent = percentOf(capacity?.size, capacity?.maxSize);
    const filesPercent = percentOf(capacity?.fileCount, capacity?.maxFiles);

    return (
        <>
            <Menu secondary={true}>
                <Menu.Item style={{ flex: 1, display: 'block' }}>
                    {capacityApi.isLoading && (
                        <Loader active={true} inline="centered" size="tiny" />
                    )}
                    {capacity && (
                        <>
                            <UsageMeter
                                label="Storage used"
                                text={`${formatBytes(capacity.size)} / ${formatBytes(
                                    capacity.maxSize
                                )}`}
                                percent={sizePercent}
                            />
                            <UsageMeter
                                label="Files"
                                text={`${capacity.fileCount} / ${capacity.maxFiles}`}
                                percent={filesPercent}
                            />
                        </>
                    )}
                </Menu.Item>
                <Menu.Menu position="right">
                    <Menu.Item>
                        <Input
                            icon="search"
                            placeholder="Filter by path"
                            aria-label="Filter files"
                            value={filterInput}
                            onChange={(e, data) => setFilterInput(data.value)}
                        />
                    </Menu.Item>
                    <Menu.Item>
                        <Button
                            as={Link}
                            to={`/org/${orgName}/formfiles/_new`}
                            positive={true}
                            icon="plus"
                            labelPosition="left"
                            content="New File"
                        />
                    </Menu.Item>
                    <Menu.Item style={{ padding: 0 }}>
                        <PaginationToolBar
                            limit={limit}
                            handleLimitChange={handleLimitChange}
                            handleNext={handleNext}
                            handlePrev={handlePrev}
                            handleFirst={handleFirst}
                            disabled={filesApi.isLoading}
                            disablePrevious={filesApi.isLoading || page <= 0}
                            disableFirst={filesApi.isLoading || page <= 0}
                            disableNext={filesApi.isLoading || !currentPage?.next}
                        />
                    </Menu.Item>
                </Menu.Menu>
            </Menu>

            {filesApi.error && <RequestErrorActivity error={filesApi.error} />}
            {capacityApi.error && <RequestErrorActivity error={capacityApi.error} />}
            {operationError && <RequestErrorActivity error={operationError} />}
            {(filesApi.isLoading || (!currentPage && !filesApi.error)) && (
                <Loader active={true} inline="centered" />
            )}
            {currentPage?.items.length === 0 && page === 0 && (
                <h3>{filter ? 'No matching form files found' : 'No form files found'}</h3>
            )}

            {currentPage && currentPage.items.length > 0 && (
                <Table celled={true} compact={true}>
                    <Table.Header>
                        <Table.Row>
                            <Table.HeaderCell>Path</Table.HeaderCell>
                            <Table.HeaderCell>Content type</Table.HeaderCell>
                            <Table.HeaderCell collapsing={true} style={{ whiteSpace: 'nowrap' }}>
                                Size
                            </Table.HeaderCell>
                            <Table.HeaderCell collapsing={true}>Visibility</Table.HeaderCell>
                            <Table.HeaderCell collapsing={true}>Actions</Table.HeaderCell>
                        </Table.Row>
                    </Table.Header>
                    <Table.Body>
                        {currentPage.items.map((file) => (
                            <Table.Row key={file.path}>
                                <Table.Cell style={{ fontFamily: 'monospace' }}>
                                    {file.path}
                                </Table.Cell>
                                <Table.Cell style={{ fontFamily: 'monospace' }}>
                                    {file.contentType}
                                </Table.Cell>
                                <Table.Cell style={{ whiteSpace: 'nowrap' }}>
                                    {formatBytes(file.size)}
                                </Table.Cell>
                                <Table.Cell>
                                    <Dropdown
                                        selection={true}
                                        value={file.visibility}
                                        options={[
                                            { key: 'public', text: 'Public', value: 'PUBLIC' },
                                            { key: 'private', text: 'Private', value: 'PRIVATE' },
                                        ]}
                                        disabled={busy}
                                        onChange={(_, data) => {
                                            handleVisibilityChange(
                                                file,
                                                data.value as CustomFormFileVisibility
                                            );
                                        }}
                                    />
                                </Table.Cell>
                                <Table.Cell collapsing={true}>
                                    <Button.Group size="mini">
                                        <Button
                                            icon="external"
                                            title="Open"
                                            onClick={() => openFile(file.path)}
                                        />
                                        <Button
                                            icon="download"
                                            title="Download"
                                            onClick={() => downloadFile(file.path)}
                                        />
                                        <Button
                                            icon={copiedPath === file.path ? 'check' : 'copy'}
                                            title="Copy URL path"
                                            onClick={() => {
                                                copyToClipboard(getFileUrl(orgName, file.path));
                                                setCopiedPath(file.path);
                                                window.setTimeout(
                                                    () => setCopiedPath(undefined),
                                                    1500
                                                );
                                            }}
                                        />
                                        <Button
                                            icon="edit"
                                            title="Rename"
                                            onClick={() => {
                                                setSelectedFile(file);
                                                setRenamePath(file.path);
                                                setRenaming(true);
                                            }}
                                        />
                                        <Button
                                            icon="users"
                                            title="Manage team access"
                                            color={
                                                file.visibility === CustomFormFileVisibility.PRIVATE
                                                    ? 'blue'
                                                    : undefined
                                            }
                                            disabled={
                                                busy ||
                                                file.visibility === CustomFormFileVisibility.PUBLIC
                                            }
                                            onClick={() => setAccessFile(file)}
                                        />
                                        <Button
                                            icon="delete"
                                            title="Delete"
                                            negative={true}
                                            onClick={() => setDeletingFile(file)}
                                        />
                                    </Button.Group>
                                </Table.Cell>
                            </Table.Row>
                        ))}
                    </Table.Body>
                </Table>
            )}

            <Modal open={renaming} onClose={() => setRenaming(false)} size="small">
                <Modal.Header>Rename form file</Modal.Header>
                <Modal.Content>
                    <Form onSubmit={handleRename}>
                        <Form.Field>
                            <label>New path</label>
                            <Input
                                value={renamePath}
                                onChange={(_, data) => setRenamePath(data.value)}
                                autoFocus={true}
                            />
                        </Form.Field>
                    </Form>
                </Modal.Content>
                <Modal.Actions>
                    <Button onClick={() => setRenaming(false)} disabled={busy}>
                        Cancel
                    </Button>
                    <Button
                        primary={true}
                        onClick={handleRename}
                        loading={busy}
                        disabled={!renamePath.trim() || busy}
                    >
                        Rename
                    </Button>
                </Modal.Actions>
            </Modal>

            <Confirm
                open={!!deletingFile}
                content={`Delete "${deletingFile?.path}"?`}
                confirmButton="Delete"
                cancelButton="Cancel"
                onCancel={() => setDeletingFile(undefined)}
                onConfirm={() => {
                    if (deletingFile) {
                        runOperation(() => apiDeleteFile(orgName, deletingFile.path));
                    }
                    setDeletingFile(undefined);
                }}
            />

            <Confirm
                open={!!makingPublicFile}
                header="Make this file public?"
                content={`Making "${makingPublicFile?.path}" public will clear all of its team access rules. Any logged-in user with the file URL will be able to access it.`}
                confirmButton="Make Public"
                cancelButton="Cancel"
                onCancel={() => setMakingPublicFile(undefined)}
                onConfirm={confirmMakePublic}
            />

            <Modal open={!!accessFile} onClose={() => setAccessFile(undefined)} size="large">
                <Modal.Header>
                    <Icon name="users" /> Team access: {accessFile?.path}
                </Modal.Header>
                <Modal.Content>
                    {accessFile && (
                        <CustomFormFileTeamAccessActivity
                            key={accessFile.path}
                            orgName={orgName}
                            path={accessFile.path}
                        />
                    )}
                </Modal.Content>
                <Modal.Actions>
                    <Button onClick={() => setAccessFile(undefined)}>Close</Button>
                </Modal.Actions>
            </Modal>
        </>
    );
};

export default CustomFormFilesActivity;
