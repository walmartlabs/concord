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
import java.util.concurrent.TimeUnit;

import static com.walmartlabs.concord.it.common.ServerClient.*;
import static com.walmartlabs.concord.it.console.Utils.DEFAULT_TEST_TIMEOUT;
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
}
