import { expect, login, test } from './fixtures'

test.describe('navigation', () => {
  test('reaches every page from the sidebar', async ({ page }) => {
    await login(page)

    await page.getByRole('link', { name: 'Cluster' }).click()
    await expect(page).toHaveURL(/#\/cluster$/)
    await expect(page.getByRole('gridcell', { name: 'trino-1', exact: true })).toBeVisible()

    await page.getByRole('link', { name: 'History' }).click()
    await expect(page).toHaveURL(/#\/history$/)
    await expect(page.getByText('20260115_100000_00001_abcde')).toBeVisible()

    await page.getByRole('link', { name: 'Routing rules' }).click()
    await expect(page).toHaveURL(/#\/routing-rules$/)
    await expect(page.getByText('Routing rule #1')).toBeVisible()

    await page.getByRole('link', { name: 'Dashboard' }).click()
    await expect(page).toHaveURL(/#\/dashboard$/)
    await expect(page.getByText('Summary')).toBeVisible()
  })

  test('keeps the session and the page across a reload', async ({ page }) => {
    await login(page)
    await page.getByRole('link', { name: 'Cluster' }).click()
    await expect(page.getByRole('gridcell', { name: 'trino-1', exact: true })).toBeVisible()

    await page.reload()

    await expect(page).toHaveURL(/#\/cluster$/)
    await expect(page.getByRole('gridcell', { name: 'trino-1', exact: true })).toBeVisible()
  })

  test('reloads once when a page of the previous build is gone after an upgrade', async ({ page, browserErrors }) => {
    // Records whether the error page was shown at any point, also before a reload
    await page.addInitScript(() => {
      new MutationObserver(() => {
        if (document.body?.textContent?.includes('Oops, something went wrong!')) {
          sessionStorage.setItem('error-page-shown', 'true')
        }
      }).observe(document, { childList: true, subtree: true })
    })
    await login(page)
    let loads = 0
    page.on('load', () => loads++)
    // The pages of the old build are gone until a reload loads the new build
    await page.route('**/assets/history-*.js', (route) => loads === 0 ? route.fulfill({ status: 404 }) : route.continue())
    await page.route('**/assets/routing-rules-*.js', (route) => loads === 1 ? route.fulfill({ status: 404 }) : route.continue())

    await page.getByRole('link', { name: 'History' }).click()

    await expect(page).toHaveURL(/#\/history$/)
    await expect(page.getByText('20260115_100000_00001_abcde')).toBeVisible()
    expect(loads).toBe(1)

    // A later upgrade while the same tab stays open
    await page.clock.setSystemTime(Date.now() + 60_000)
    await page.getByRole('link', { name: 'Routing rules' }).click()

    await expect(page).toHaveURL(/#\/routing-rules$/)
    await expect(page.getByText('Routing rule #1')).toBeVisible()
    expect(loads).toBe(2)
    expect(await page.evaluate(() => sessionStorage.getItem('error-page-shown'))).toBeNull()
    expect(browserErrors.length).toBeGreaterThan(0)
    expect(browserErrors.every((error) => error.includes('status of 404'))).toBe(true)
    browserErrors.length = 0
  })

  test('does not reload in a loop when a page is missing', async ({ page, browserErrors }) => {
    await login(page)
    let loads = 0
    page.on('load', () => loads++)
    await page.route('**/assets/history-*.js', (route) => route.fulfill({ status: 404 }))

    await page.getByRole('link', { name: 'History' }).click()

    await expect(page.getByText('Oops, something went wrong!')).toBeVisible()
    expect(loads).toBe(1)
    browserErrors.length = 0
  })

  test('cycles the theme', async ({ page }) => {
    await page.emulateMedia({ colorScheme: 'light' })
    await login(page)
    const body = page.locator('body')
    const themeButton = page.getByRole('button', { name: 'Switch Theme' })

    await expect(body).not.toHaveAttribute('theme-mode', 'dark')
    await themeButton.click()
    await expect(body).toHaveClass(/light/)
    await themeButton.click()
    await expect(body).toHaveClass(/dark/)
    await expect(body).toHaveAttribute('theme-mode', 'dark')
  })

  test('shows the profile of the signed-in user', async ({ page }) => {
    await login(page)
    await page.locator('header').getByRole('button').last().hover()
    await page.getByText('Profile').click()

    const dialog = page.getByRole('dialog')
    await expect(dialog.getByText('admin-id', { exact: true })).toBeVisible()
    await expect(dialog.getByText('ADMIN', { exact: true })).toBeVisible()
  })

  test.describe('with a disabled page', () => {
    test.use({ mockOptions: { disablePages: ['routing-rules'] } })

    test('hides the page from the sidebar', async ({ page }) => {
      await login(page)

      await expect(page.getByRole('link', { name: 'History' })).toBeVisible()
      await expect(page.getByRole('link', { name: 'Routing rules' })).toHaveCount(0)
    })
  })
})
