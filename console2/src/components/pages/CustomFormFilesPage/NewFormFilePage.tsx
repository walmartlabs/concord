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
import { useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { Breadcrumb, Button, Container, Form, Header, Input, Segment } from 'semantic-ui-react';
import { RequestError } from '../../../api/common';
import { upload } from '../../../api/org/customFormFiles';
import { LoadingState } from '../../../App';
import { MainToolbar } from '../../molecules';
import { RequestErrorActivity } from '../../organisms';

const NewFormFilePage = () => {
    const { orgName = '' } = useParams();
    const navigate = useNavigate();
    const loading = React.useContext(LoadingState);
    const stickyRef = useRef(null);
    const [file, setFile] = useState<File>();
    const [path, setPath] = useState('');
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState<RequestError>();
    const listUrl = `/org/${orgName}/formfiles`;

    const handleSubmit = async () => {
        if (!file || !path.trim() || busy) {
            return;
        }
        setBusy(true);
        setError(undefined);
        try {
            await upload(orgName, path.trim(), file);
            navigate(listUrl);
        } catch (e) {
            setError(e as RequestError);
        } finally {
            setBusy(false);
        }
    };

    return (
        <div ref={stickyRef}>
            <MainToolbar
                loading={loading || busy}
                stickyRef={stickyRef}
                breadcrumbs={
                    <Breadcrumb size="big">
                        <Breadcrumb.Section>
                            <Link to="/org">Organizations</Link>
                        </Breadcrumb.Section>
                        <Breadcrumb.Divider />
                        <Breadcrumb.Section>
                            <Link to={listUrl}>{orgName}</Link>
                        </Breadcrumb.Section>
                        <Breadcrumb.Divider />
                        <Breadcrumb.Section>
                            <Link to={listUrl}>Form Files</Link>
                        </Breadcrumb.Section>
                        <Breadcrumb.Divider />
                        <Breadcrumb.Section active={true}>New File</Breadcrumb.Section>
                    </Breadcrumb>
                }
            />
            <Segment basic={true}>
                <Container text={true}>
                    <Header>New Form File</Header>
                    {error && <RequestErrorActivity error={error} />}
                    <Form onSubmit={handleSubmit}>
                        <Form.Field required={true}>
                            <label htmlFor="form-file">File</label>
                            <input
                                id="form-file"
                                type="file"
                                disabled={busy}
                                onChange={(event) => {
                                    const selected = event.target.files?.[0];
                                    setFile(selected);
                                    if (selected) {
                                        setPath(selected.name);
                                    }
                                }}
                            />
                        </Form.Field>
                        <Form.Field required={true}>
                            <label htmlFor="form-file-path">Path</label>
                            <Input
                                id="form-file-path"
                                placeholder="forms/<name>/file"
                                value={path}
                                disabled={busy}
                                onChange={(_, data) => setPath(data.value)}
                            />
                        </Form.Field>
                        <Button
                            type="submit"
                            primary={true}
                            loading={busy}
                            disabled={busy || !file || !path.trim()}
                        >
                            Upload
                        </Button>
                        <Button as={Link} to={listUrl} disabled={busy}>
                            Cancel
                        </Button>
                    </Form>
                </Container>
            </Segment>
        </div>
    );
};

export default NewFormFilePage;
