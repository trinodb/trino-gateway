import { expect, login, test } from './fixtures'

test.describe('dashboard', () => {
  test('shows the summary and renders both charts', async ({ page }) => {
    await login(page)

    const summary = page.locator('.semi-descriptions')
    await expect(summary).toContainText('Started at2026-01-15 08:30:00')
    await expect(summary).toContainText('Backends2')
    await expect(summary).toContainText('Backends online1')
    await expect(summary).toContainText('Backends unhealthy1')
    await expect(summary).toContainText('QPH120')
    await expect(summary).toContainText('Average QPM2.00')
    await expect(summary).toContainText('Average QPS0.03')

    // ECharts draws each chart into its own canvas.
    await expect(page.locator('canvas')).toHaveCount(2)
    for (const canvas of await page.locator('canvas').all()) {
      const box = await canvas.boundingBox()
      expect(box?.width).toBeGreaterThan(100)
      expect(box?.height).toBeGreaterThan(100)
    }
  })

  test('explains a metric in a tooltip', async ({ page }) => {
    await login(page)
    await page.getByRole('img', { name: 'help_circle' }).first().hover()

    await expect(page.getByText('The number of queries in the past hour')).toBeVisible()
  })

  test('follows the timezone selection', async ({ page }) => {
    await login(page)
    const summary = page.locator('.semi-descriptions')
    await expect(summary).toContainText('2026-01-15 08:30:00')

    await page.locator('header .semi-select').click()
    await page.locator('.semi-select-option-list input, header .semi-select input').first().fill('Asia/Tokyo')
    await page.getByRole('option', { name: 'Asia/Tokyo' }).click()

    await expect(summary).toContainText('2026-01-15 17:30:00')
  })

  test('links the backend count to the cluster page', async ({ page }) => {
    await login(page)
    await page.locator('.semi-descriptions').getByText('2', { exact: true }).first().click()

    await expect(page).toHaveURL(/#\/cluster$/)
  })

  test('auto-reloads summary query counts on the selected interval', async ({ page }) => {
    await login(page)
    const summary = page.locator('.semi-descriptions')
    await expect(summary).toContainText('QPH120')

    let pollCount = 0
    await page.route('**/webapp/getDistribution', async (route) => {
      pollCount++
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          code: 200,
          msg: 'Successful.',
          data: {
            totalBackendCount: 2,
            offlineBackendCount: 1,
            onlineBackendCount: 1,
            healthyBackendCount: 1,
            unhealthyBackendCount: 1,
            totalQueryCount: 200 + pollCount,
            averageQueryCountMinute: 3.5,
            averageQueryCountSecond: 0.06,
            startTime: '2026-01-15T08:30:00Z',
            distributionChart: [],
            lineChart: {},
          },
        }),
      })
    })

    await page.locator('.semi-card-header .semi-select').click()
    await page.getByRole('option', { name: '1s' }).click()

    await expect.poll(() => pollCount, { timeout: 5000 }).toBeGreaterThanOrEqual(2)
    await expect(summary).toContainText(`QPH${200 + pollCount}`)
    const storedInterval = await page.evaluate(() => localStorage.getItem('gateway-dashboard-auto-reload'))
    expect(storedInterval).toBe('1000')
  })
})
