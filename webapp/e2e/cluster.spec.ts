import { backends, expect, login, readOnlyUser, test } from './fixtures'

test.describe('cluster', () => {
  test.beforeEach(async ({ page }) => {
    await login(page)
    await page.getByRole('link', { name: 'Cluster' }).click()
    await expect(page.getByRole('gridcell', { name: 'trino-1', exact: true })).toBeVisible()
  })

  test('lists the backends', async ({ page }) => {
    const first = page.getByRole('row').filter({ hasText: 'trino-1' })
    await expect(first).toContainText('adhoc')
    await expect(first).toContainText('http://trino-1.internal:8080')
    await expect(first).toContainText('prod')
    await expect(first).toContainText('HEALTHY')
    await expect(first.getByRole('switch')).toBeChecked()

    const second = page.getByRole('row').filter({ hasText: 'trino-2' })
    await expect(second).toContainText('UNHEALTHY')
    await expect(second.getByRole('switch')).not.toBeChecked()
  })

  test('deactivates a backend with the switch', async ({ page, api }) => {
    await page.getByRole('row').filter({ hasText: 'trino-1' }).getByRole('switch').click()

    await expect.poll(() => api.callsTo('/webapp/updateBackend').length).toBe(1)
    expect(api.callsTo('/webapp/updateBackend')[0].body).toMatchObject({
      name: 'trino-1',
      active: false,
    })
  })

  test('creates a backend', async ({ page, api }) => {
    await page.getByRole('button', { name: 'Create' }).click()
    const dialog = page.getByRole('dialog')
    await dialog.locator('#name').fill('trino-3')
    await dialog.locator('#routingGroup').fill('adhoc')
    await dialog.locator('#proxyTo').fill('http://trino-3.internal:8080')
    await dialog.locator('#externalUrl').fill('https://trino-3.example.com')
    await dialog.locator('button', { hasText: 'Confirm' }).click()

    await expect(page.getByText('Cluster created successfully')).toBeVisible()
    expect(api.callsTo('/webapp/saveBackend')[0].body).toMatchObject({
      name: 'trino-3',
      routingGroup: 'adhoc',
      proxyTo: 'http://trino-3.internal:8080',
      externalUrl: 'https://trino-3.example.com',
      active: false,
    })
  })

  test('edits a backend', async ({ page, api }) => {
    await page.getByRole('row').filter({ hasText: 'trino-1' }).getByRole('button', { name: 'Edit' }).click()
    const dialog = page.getByRole('dialog')
    await expect(dialog.locator('#name')).toBeDisabled()
    await expect(dialog.locator('#name')).toHaveValue('trino-1')
    await dialog.locator('#routingGroup').fill('etl')
    await dialog.locator('button', { hasText: 'Confirm' }).click()

    await expect(page.getByText('Cluster updated successfully')).toBeVisible()
    expect(api.callsTo('/webapp/updateBackend')[0].body).toMatchObject({
      name: 'trino-1',
      routingGroup: 'etl',
      proxyTo: backends[0].proxyTo,
    })
  })

  test('deletes a backend after confirmation', async ({ page, api }) => {
    await page.getByRole('row').filter({ hasText: 'trino-2' }).getByRole('button', { name: 'Delete' }).click()
    const dialog = page.getByRole('dialog')
    await expect(dialog).toContainText('Are you sure you want to delete the cluster "trino-2"?')
    await dialog.locator('button', { hasText: 'Delete' }).click()

    await expect(page.getByText('Cluster deleted successfully')).toBeVisible()
    expect(api.callsTo('/webapp/deleteBackend')[0].body).toEqual({ name: 'trino-2' })
  })

  test('auto-reloads backend stats on the selected interval and manual refresh', async ({ page, api }) => {
    let pollCount = 0
    await page.route('**/webapp/getAllBackends', async (route) => {
      pollCount++
      const updatedBackends = backends.map((backend) =>
        backend.name === 'trino-1'
          ? { ...backend, queued: 10 + pollCount, running: 20 + pollCount }
          : backend,
      )
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ code: 200, msg: 'Successful.', data: updatedBackends }),
      })
    })

    // Manual refresh triggers an immediate fetch while Auto-reload is Off
    const initialCalls = api.callsTo('/webapp/getAllBackends').length
    await page.getByRole('button', { name: 'Refresh now' }).click()
    await expect(page.getByRole('row').filter({ hasText: 'trino-1' })).toContainText('11')
    await expect(page.getByRole('row').filter({ hasText: 'trino-1' })).toContainText('21')
    expect(pollCount).toBe(1)
    expect(initialCalls).toBeGreaterThanOrEqual(1)

    // Selecting 1s persists the preference and polls automatically
    await page.locator('.semi-select').filter({ hasText: 'Auto-reload' }).click()
    await page.getByRole('option', { name: '1s' }).click()

    await expect.poll(() => pollCount, { timeout: 5000 }).toBeGreaterThanOrEqual(3)
    await expect(page.getByRole('row').filter({ hasText: 'trino-1' })).toContainText(String(20 + pollCount))
    const storedInterval = await page.evaluate(() => localStorage.getItem('gateway-cluster-auto-reload'))
    expect(storedInterval).toBe('1000')
  })
})

test.describe('cluster as a read-only user', () => {
  test.use({ mockOptions: { user: readOnlyUser } })

  test('offers no changes', async ({ page }) => {
    await login(page, 'reader')
    await page.getByRole('link', { name: 'Cluster' }).click()
    const row = page.getByRole('row').filter({ hasText: 'trino-1' })

    await expect(row).toBeVisible()
    await expect(row.getByRole('switch')).toBeDisabled()
    await expect(page.getByRole('button', { name: 'Create' })).toHaveCount(0)
    await expect(page.getByRole('button', { name: 'Edit' })).toHaveCount(0)
  })
})
