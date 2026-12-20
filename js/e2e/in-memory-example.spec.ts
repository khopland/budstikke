import { expect, test, type Page } from "@playwright/test";

async function openConnectedExample(page: Page) {
  await page.goto("/");
  await expect(page.getByText("Live updates: live", { exact: true })).toBeVisible();
  await expect(page.getByText("Watch both query caches refresh", { exact: true })).toBeVisible();
}

test("an invalidation refreshes every connected browser page", async ({ browser }, testInfo) => {
  const context = await browser.newContext();
  const writer = await context.newPage();
  const observer = await context.newPage();
  await Promise.all([openConnectedExample(writer), openConnectedExample(observer)]);
  let subscribes = 0;
  observer.on("request", (request) => {
    if (request.method() === "POST" && new URL(request.url()).pathname === "/budstikke/live") subscribes++;
  });

  const title = `Added through ${testInfo.project.name} at ${Date.now()}`;
  await writer.getByPlaceholder("Add a todo").fill(title);
  await writer.getByRole("button", { name: "Add" }).click();

  await expect(observer.getByText(title, { exact: true })).toBeVisible();

  // The refetch read the same tags, so it reuses the open stream, also after the old token's release delay.
  await observer.waitForTimeout(2_500);
  expect(subscribes).toBe(0);
  await expect(observer.getByText("Live updates: live", { exact: true })).toBeVisible();
});
