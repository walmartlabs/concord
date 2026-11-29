package com.walmartlabs.concord.it.console;

/*-
 * *****
 * Concord
 * -----
 * Copyright (C) 2017 - 2018 Walmart Inc.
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

import com.walmartlabs.concord.client2.*;
import com.walmartlabs.concord.client2.impl.ContentType;
import com.walmartlabs.concord.client2.impl.RequestBody;
import com.walmartlabs.concord.it.common.ITUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.WebDriverWait;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.walmartlabs.concord.it.common.ServerClient.*;
import static com.walmartlabs.concord.it.console.Utils.DEFAULT_TEST_TIMEOUT;
import static java.util.Comparator.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Console must be running in Docker, i.e. API redirects must be correctly working.
 */
@Timeout(value = DEFAULT_TEST_TIMEOUT, unit = TimeUnit.MILLISECONDS)
public class CustomFormsIT {

    @RegisterExtension
    public static ConcordServerRule serverRule = new ConcordServerRule();

    @RegisterExtension
    public static ConcordConsoleRule consoleRule = new ConcordConsoleRule();

    @SuppressWarnings("unchecked")
    @Test
    public void test() throws Exception {
        ApiClient client = serverRule.getClient();

        // ---

        String gitUrl = ITUtils.createGitRepo(CustomFormsIT.class, "customForm");

        // ---

        String orgName = "org_" + ITUtils.randomString();

        OrganizationsApi organizationsApi = new OrganizationsApi(client);
        organizationsApi.createOrUpdateOrg(new OrganizationEntry().name(orgName));

        String projectName = "project_" + ITUtils.randomString();
        String repoName = "test";

        ProjectsApi projectsApi = new ProjectsApi(client);
        projectsApi.createOrUpdateProject(orgName, new ProjectEntry()
                .name(projectName)
                .repositories(Collections.singletonMap(repoName, new RepositoryEntry()
                        .url(gitUrl)
                        .branch("master"))));

        // ---

        consoleRule.login(Concord.ADMIN_API_KEY);

        // ---

        String testValue = "test_" + ITUtils.randomString();

        Map<String, Object> input = new HashMap<>();
        input.put("org", orgName);
        input.put("project", projectName);
        input.put("repo", repoName);
        input.put("arguments.testValue", testValue);

        StartProcessResponse spr = serverRule.start(input);
        assertNotNull(spr.getInstanceId());

        ProcessEntry pir = waitForStatus(client, spr.getInstanceId(), ProcessEntry.StatusEnum.SUSPENDED);

        String url = "/#/process/" + spr.getInstanceId() + "/wizard";
        consoleRule.navigateToRelative(url);

        //  -- validate form rules and submit it

        By selector = By.id("testValue");
        WebElement element = consoleRule.waitFor(selector);
        assertEquals(testValue, element.getText());

        Map<String, Object> formFields = (Map<String, Object>) consoleRule.executeJavaScript("return data.definitions");
        Map<String, Object> fieldX = (Map<String, Object>) formFields.get("x");
        List<Object> allowedValues = (List<Object>) fieldX.get("allow");
        assertEquals(2, allowedValues.size(), "Expression object should have added two allowed values");

        WebElement submitButton = consoleRule.waitFor(By.id("submitButton"));
        submitButton.click();

        //  -- validate log output

        pir = waitForCompletion(client, pir.getInstanceId());

        byte[] ab = serverRule.getLog(pir.getInstanceId());
        assertLog(".*uploaded contents: \\{hello=world\\}.*", ab);
    }

    @Test
    public void testCustomFormLoadsOrganizationFile() throws Exception {
        ApiClient client = serverRule.getClient();

        String orgName = "org_" + ITUtils.randomString();
        new OrganizationsApi(client).createOrUpdateOrg(new OrganizationEntry().name(orgName));

        String filePath = "forms/testForm/logo.svg";
        String fileUrl = "/api/v1/org/" + orgName + "/formfiles/" + filePath;
        byte[] svg = """
                        <svg xmlns="http://www.w3.org/2000/svg" width="32" height="32">
                          <rect width="32" height="32" fill="#36c"/>
                        </svg>
                        """.getBytes(StandardCharsets.UTF_8);
        new CustomFormFilesApi(client).uploadCustomFormFile(orgName, filePath, "PUBLIC",
                Map.of("file", RequestBody.create(ContentType.create("image/svg+xml"), svg)));

        Path repoDir = ITUtils.createTempDir();
        Files.writeString(repoDir.resolve("concord.yml"), """
                flows:
                  default:
                    - form: testForm
                      values:
                        logoUrl: "${logoUrl}"

                forms:
                  testForm:
                    - logoUrl: { type: "string" }
                """);
        Path formDir = repoDir.resolve("forms/testForm");
        Files.createDirectories(formDir);
        Files.writeString(formDir.resolve("index.html"), """
                <!doctype html>
                <html>
                <head><script src="data.js"></script></head>
                <body>
                <img id="organizationLogo" alt="Organization logo">
                <script>
                  document.getElementById("organizationLogo").src = data.values.logoUrl;
                </script>
                </body>
                </html>
                """);
        String repoUrl = ITUtils.createGitRepo(repoDir);

        String projectName = "project_" + ITUtils.randomString();
        new ProjectsApi(client).createOrUpdateProject(orgName, new ProjectEntry()
                .name(projectName)
                .repositories(Collections.singletonMap("test", new RepositoryEntry()
                        .url(repoUrl)
                        .branch("master"))));

        consoleRule.login(Concord.ADMIN_API_KEY);

        Map<String, Object> input = new HashMap<>();
        input.put("org", orgName);
        input.put("project", projectName);
        input.put("repo", "test");
        input.put("arguments.logoUrl", fileUrl);

        StartProcessResponse response = serverRule.start(input);
        assertNotNull(response.getInstanceId());
        waitForStatus(client, response.getInstanceId(), ProcessEntry.StatusEnum.SUSPENDED);

        consoleRule.navigateToRelative("/#/process/" + response.getInstanceId() + "/wizard");
        WebElement logo = consoleRule.waitFor(By.id("organizationLogo"));
        assertTrue(logo.getAttribute("src").endsWith(fileUrl),
                "image URL should include the organization and file path");

        new WebDriverWait(consoleRule.getDriver(), Duration.ofSeconds(10)).until(driver ->
                (Boolean) ((JavascriptExecutor) driver).executeScript(
                        "const image = document.getElementById('organizationLogo'); " +
                                "return image.complete && image.naturalWidth > 0;"));
    }

    @Test
    public void testFormFilesOrganizationTab() throws Exception {
        ApiClient client = serverRule.getClient();
        String orgName = "org_" + ITUtils.randomString();
        new OrganizationsApi(client).createOrUpdateOrg(new OrganizationEntry().name(orgName));

        consoleRule.login(Concord.ADMIN_API_KEY);
        consoleRule.navigateToRelative("/#/org/" + orgName + "/project");
        consoleRule.waitForLoad();

        consoleRule.waitFor(By.linkText("Form Files")).click();
        consoleRule.waitFor(By.linkText("New File")).click();
        consoleRule.waitFor(By.xpath("//button[normalize-space()='Upload']"));
        consoleRule.waitFor(By.linkText("Cancel")).click();
        consoleRule.waitFor(By.linkText("New File"));
        assertTrue(consoleRule.waitFor(By.linkText("Form Files")).findElement(By.xpath(".."))
                .getAttribute("class").contains("active"));
        assertNotNull(consoleRule.waitFor(By.linkText("Projects")));

        consoleRule.navigateToRelative("/#/org/" + orgName + "/formfiles/files");
        consoleRule.waitFor(By.linkText("New File"));
        new WebDriverWait(consoleRule.getDriver(), Duration.ofSeconds(10)).until(driver ->
                driver.getCurrentUrl().endsWith("/formfiles"));
    }

    @Test
    public void testImportedCustomFormAssets() throws Exception {
        ApiClient client = serverRule.getClient();
        String importedRepoUrl = ITUtils.createGitRepo(CustomFormsIT.class, "customForm");

        Path mainRepoDir = ITUtils.createTempDir();
        Files.writeString(mainRepoDir.resolve("concord.yml"), """
                imports:
                  - git:
                      url: "%s"
                      version: master

                flows:
                  default:
                    - form: testForm
                      values:
                        testValue: "${testValue}"

                forms:
                  testForm:
                    - testValue: { type: "string" }
                """.formatted(importedRepoUrl));
        String mainRepoUrl = ITUtils.createGitRepo(mainRepoDir);

        String orgName = "org_" + ITUtils.randomString();
        new OrganizationsApi(client).createOrUpdateOrg(new OrganizationEntry().name(orgName));

        String projectName = "project_" + ITUtils.randomString();
        String repoName = "test";
        new ProjectsApi(client).createOrUpdateProject(orgName, new ProjectEntry()
                .name(projectName)
                .repositories(Collections.singletonMap(repoName, new RepositoryEntry()
                        .url(mainRepoUrl)
                        .branch("master"))));

        consoleRule.login(Concord.ADMIN_API_KEY);

        String testValue = "imported_" + ITUtils.randomString();
        Map<String, Object> input = new HashMap<>();
        input.put("org", orgName);
        input.put("project", projectName);
        input.put("repo", repoName);
        input.put("arguments.testValue", testValue);

        StartProcessResponse response = serverRule.start(input);
        assertNotNull(response.getInstanceId());
        waitForStatus(client, response.getInstanceId(), ProcessEntry.StatusEnum.SUSPENDED);

        List<FormListEntry> forms = new ProcessFormsApi(client).listProcessForms(response.getInstanceId());
        assertEquals(1, forms.size());
        assertTrue(forms.get(0).getCustom(), "imported custom form should be marked as custom");

        consoleRule.navigateToRelative("/#/process/" + response.getInstanceId() + "/wizard");
        WebElement customFormValue = consoleRule.waitFor(By.id("testValue"));
        assertEquals(testValue, customFormValue.getText());
    }

    @Test
    public void testCachedFormDoesNotNeedSources() throws Exception {
        ImportedFormProcess process = startImportedFormProcess();

        consoleRule.navigateToRelative(process.wizardUrl());
        assertEquals(process.testValue(), consoleRule.waitFor(By.id("testValue")).getText());

        // the form is now cached; the sources are no longer needed to serve it
        deleteRecursively(Path.of(process.importedRepoUrl()));
        deleteRecursively(Path.of(process.mainRepoUrl()));

        consoleRule.getDriver().navigate().refresh();
        assertEquals(process.testValue(), consoleRule.waitFor(By.id("testValue")).getText());
    }

    @Test
    public void testImportedFormAfterResume() throws Exception {
        ImportedFormProcess process = startImportedFormProcess();

        consoleRule.navigateToRelative(process.wizardUrl());
        assertEquals(process.testValue(), consoleRule.waitFor(By.id("testValue")).getText());
        consoleRule.waitFor(By.id("submitButton")).click();

        // the resumed process suspends on the second form, which is served from the retained state
        String expected = process.testValue() + "_second";
        long deadline = System.currentTimeMillis() + 30_000;
        String actual = null;
        while (System.currentTimeMillis() < deadline) {
            consoleRule.navigateToRelative(process.wizardUrl());
            consoleRule.getDriver().navigate().refresh();
            actual = consoleRule.waitFor(By.id("testValue")).getText();
            if (expected.equals(actual)) {
                break;
            }
            Thread.sleep(1000);
        }
        assertEquals(expected, actual);
    }

    @Test
    public void testImportedFormInForkedProcess() throws Exception {
        ImportedFormProcess parent = startImportedFormProcess("""
                  default:
                    - task: concord
                      in:
                        action: fork
                        entryPoint: child
                        sync: false
                    - form: testForm
                      values:
                        testValue: "${testValue}"
                  child:
                    - form: testForm
                      values:
                        testValue: "${testValue}_child"
                """);

        ApiClient client = serverRule.getClient();
        List<ProcessEntry> children = new ProcessApi(client).listSubprocesses(UUID.fromString(parent.instanceId()), null);
        assertEquals(1, children.size());
        UUID childId = children.get(0).getInstanceId();
        waitForStatus(client, childId, ProcessEntry.StatusEnum.SUSPENDED);

        // the child must get the parent's pinned sources, so it's served without the sources
        deleteRecursively(Path.of(parent.importedRepoUrl()));
        deleteRecursively(Path.of(parent.mainRepoUrl()));

        consoleRule.navigateToRelative("/#/process/" + childId + "/wizard");
        assertEquals(parent.testValue() + "_child", consoleRule.waitFor(By.id("testValue")).getText());
    }

    @Test
    public void testRetainedFormLoadsSharedFilesFromGit() throws Exception {
        ApiClient client = serverRule.getClient();

        Path repoDir = ITUtils.createTempDir();
        Files.writeString(repoDir.resolve("concord.yml"), """
                flows:
                  default:
                    - form: retainedForm

                forms:
                  retainedForm:
                    - x: { type: "string?" }
                """);
        Path sharedDir = Files.createDirectories(repoDir.resolve("forms/shared"));
        Files.writeString(sharedDir.resolve("marker.js"),
                "document.getElementById('sharedMarker').textContent = 'shared-from-git';");
        String repoUrl = ITUtils.createGitRepo(repoDir);

        String orgName = "org_" + ITUtils.randomString();
        new OrganizationsApi(client).createOrUpdateOrg(new OrganizationEntry().name(orgName));
        String projectName = "project_" + ITUtils.randomString();
        new ProjectsApi(client).createOrUpdateProject(orgName, new ProjectEntry()
                .name(projectName)
                .repositories(Collections.singletonMap("test", new RepositoryEntry()
                        .url(repoUrl)
                        .branch("master"))));

        consoleRule.login(Concord.ADMIN_API_KEY);

        // the form itself is supplied in the payload, so it is retained in the process state
        byte[] page = """
                <!doctype html>
                <html>
                <body>
                <div id="sharedMarker">missing</div>
                <script src="../shared/marker.js"></script>
                </body>
                </html>
                """.getBytes(StandardCharsets.UTF_8);
        Map<String, Object> input = new HashMap<>();
        input.put("org", orgName);
        input.put("project", projectName);
        input.put("repo", "test");
        input.put("forms/retainedForm/index.html", page);

        StartProcessResponse response = serverRule.start(input);
        waitForStatus(client, response.getInstanceId(), ProcessEntry.StatusEnum.SUSPENDED);

        consoleRule.navigateToRelative("/#/process/" + response.getInstanceId() + "/wizard");
        new WebDriverWait(consoleRule.getDriver(), Duration.ofSeconds(10)).until(driver ->
                "shared-from-git".equals(driver.findElement(By.id("sharedMarker")).getText()));
    }

    private record ImportedFormProcess(String instanceId, String importedRepoUrl, String mainRepoUrl, String testValue) {

        String wizardUrl() {
            return "/#/process/" + instanceId + "/wizard";
        }
    }

    private ImportedFormProcess startImportedFormProcess() throws Exception {
        return startImportedFormProcess("""
                  default:
                    - form: testForm
                      values:
                        testValue: "${testValue}"
                    - form: testForm
                      values:
                        testValue: "${testValue}_second"
                """);
    }

    private ImportedFormProcess startImportedFormProcess(String flows) throws Exception {
        ApiClient client = serverRule.getClient();
        String importedRepoUrl = ITUtils.createGitRepo(CustomFormsIT.class, "customForm");

        Path mainRepoDir = ITUtils.createTempDir();
        Files.writeString(mainRepoDir.resolve("concord.yml"), """
                imports:
                  - git:
                      url: "%s"
                      version: master

                flows:
                %s

                forms:
                  testForm:
                    - testValue: { type: "string" }
                """.formatted(importedRepoUrl, flows));
        String mainRepoUrl = ITUtils.createGitRepo(mainRepoDir);

        String orgName = "org_" + ITUtils.randomString();
        new OrganizationsApi(client).createOrUpdateOrg(new OrganizationEntry().name(orgName));

        String projectName = "project_" + ITUtils.randomString();
        String repoName = "test";
        new ProjectsApi(client).createOrUpdateProject(orgName, new ProjectEntry()
                .name(projectName)
                .repositories(Collections.singletonMap(repoName, new RepositoryEntry()
                        .url(mainRepoUrl)
                        .branch("master"))));

        consoleRule.login(Concord.ADMIN_API_KEY);

        String testValue = "cached_" + ITUtils.randomString();
        Map<String, Object> input = new HashMap<>();
        input.put("org", orgName);
        input.put("project", projectName);
        input.put("repo", repoName);
        input.put("arguments.testValue", testValue);

        StartProcessResponse response = serverRule.start(input);
        waitForStatus(client, response.getInstanceId(), ProcessEntry.StatusEnum.SUSPENDED);
        return new ImportedFormProcess(response.getInstanceId().toString(), importedRepoUrl, mainRepoUrl, testValue);
    }

    private static void deleteRecursively(Path dir) throws Exception {
        try (var paths = Files.walk(dir)) {
            paths.sorted(reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }
}
