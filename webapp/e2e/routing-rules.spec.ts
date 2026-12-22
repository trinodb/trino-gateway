import { Route } from '@playwright/test'
import { expect, login, readOnlyUser, removeExpectedError, routingRules, test } from './fixtures'

const respondWith = (data: unknown) => (route: Route) =>
  route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({ code: 200, msg: 'Successful.', data }),
  })

test.describe('routing rules', () => {
  test('lists the rules read-only until edited', async ({ page }) => {
    await login(page)
    await page.getByRole('link', { name: 'Routing rules' }).click()

    const first = page.locator('.semi-card').filter({ hasText: 'Routing rule #1' })
    await expect(first.locator('#name')).toHaveValue('airflow')
    await expect(first.locator('#description')).toHaveValue('Route airflow queries to etl')
    await expect(first.locator('#condition')).toHaveValue(routingRules[0].condition)
    await expect(first.locator('#description')).toBeDisabled()
    await expect(page.getByText('Routing rule #2')).toBeVisible()
  })

  test('edits and saves a rule', async ({ page, api }) => {
    await login(page)
    await page.getByRole('link', { name: 'Routing rules' }).click()

    const first = page.locator('.semi-card').filter({ hasText: 'Routing rule #1' })
    await first.getByRole('button', { name: 'Edit' }).click()
    await expect(first.locator('#name')).toBeDisabled()
    await first.locator('#description').fill('Airflow goes to etl')
    await first.getByRole('button', { name: 'Save' }).click()

    await expect(page.getByText('Routing rule updated successfully')).toBeVisible()
    expect(api.callsTo('/webapp/updateRoutingRules')[0].body).toMatchObject({
      name: 'airflow',
      description: 'Airflow goes to etl',
      condition: routingRules[0].condition,
      actions: routingRules[0].actions,
      enabled: true,
    })
    await expect(first.locator('#description')).toBeDisabled()
    await expect(first.locator('#description')).toHaveValue('Airflow goes to etl')
  })

  test('keeps multi-line actions and reloads the rules when the priority changes', async ({ page, api }) => {
    await login(page)
    await page.getByRole('link', { name: 'Routing rules' }).click()

    const first = page.locator('.semi-card').filter({ hasText: 'Routing rule #1' })
    await first.getByRole('button', { name: 'Edit' }).click()
    await first.locator('#priority').fill('5')
    await first.locator('#actions').fill('result.put("routingGroup", "etl")\nstate.put("matched", true)')
    await first.getByRole('button', { name: 'Save' }).click()

    await expect(page.getByText('Routing rule updated successfully')).toBeVisible()
    expect(api.callsTo('/webapp/updateRoutingRules')[0].body).toMatchObject({
      name: 'airflow',
      priority: 5,
      actions: ['result.put("routingGroup", "etl")', 'state.put("matched", true)'],
    })
    await expect.poll(() => api.callsTo('/webapp/getRoutingRules').length).toBe(2)
  })

  test('creates a rule', async ({ page, api }) => {
    await login(page)
    await page.getByRole('link', { name: 'Routing rules' }).click()

    await page.getByRole('button', { name: 'Add rule' }).click()
    const dialog = page.getByRole('dialog')
    await dialog.locator('#name').fill('dbt')
    await dialog.locator('#description').fill('Route dbt queries to etl')
    await dialog.locator('#priority').fill('2')
    await dialog.locator('#condition').fill('request.getHeader("X-Trino-Source") == "dbt"')
    await dialog.locator('#actions').fill('result.put("routingGroup", "etl")\n\nstate.put("matched", true)')
    await dialog.locator('button', { hasText: 'Confirm' }).click()

    await expect(page.getByText('Routing rule created successfully')).toBeVisible()
    expect(api.callsTo('/webapp/createRoutingRule')[0].body).toEqual({
      name: 'dbt',
      description: 'Route dbt queries to etl',
      priority: 2,
      condition: 'request.getHeader("X-Trino-Source") == "dbt"',
      actions: ['result.put("routingGroup", "etl")', 'state.put("matched", true)'],
      enabled: true,
    })
    await expect(dialog).toBeHidden()
    await expect.poll(() => api.callsTo('/webapp/getRoutingRules').length).toBe(2)
  })

  test('keeps the add dialog open until the required fields are set', async ({ page, api }) => {
    await login(page)
    await page.getByRole('link', { name: 'Routing rules' }).click()

    await page.getByRole('button', { name: 'Add rule' }).click()
    const dialog = page.getByRole('dialog')
    await dialog.locator('#name').fill('incomplete')
    await dialog.locator('button', { hasText: 'Confirm' }).click()

    await expect(dialog).toBeVisible()
    expect(api.callsTo('/webapp/createRoutingRule')).toHaveLength(0)
  })

  test.describe('when the server rejects a rule', () => {
    test.use({
      mockOptions: {
        overrides: {
          '/webapp/createRoutingRule': (route) =>
            route.fulfill({
              status: 400,
              contentType: 'application/json',
              body: JSON.stringify({ code: 400, msg: "Invalid MVEL expression in routing rule 'dbt'", data: null }),
            }),
        },
      },
    })

    test('shows the reason and keeps the add dialog open', async ({ page, browserErrors }) => {
      await login(page)
      await page.getByRole('link', { name: 'Routing rules' }).click()

      await page.getByRole('button', { name: 'Add rule' }).click()
      const dialog = page.getByRole('dialog')
      await dialog.locator('#name').fill('dbt')
      await dialog.locator('#condition').fill('request.getHeader(')
      await dialog.locator('#actions').fill('result.put("routingGroup", "etl")')
      await dialog.locator('button', { hasText: 'Confirm' }).click()

      await expect(page.getByText("Invalid MVEL expression in routing rule 'dbt'")).toBeVisible()
      await expect(dialog).toBeVisible()

      removeExpectedError(browserErrors, 'status of 400')
    })
  })

  test('deletes a rule after confirmation', async ({ page, api }) => {
    await login(page)
    await page.getByRole('link', { name: 'Routing rules' }).click()

    const first = page.locator('.semi-card').filter({ hasText: 'Routing rule #1' })
    await first.getByRole('button', { name: 'Delete' }).click()
    const confirmation = page.getByRole('dialog').filter({ hasText: 'Delete this routing rule?' })
    await expect(confirmation).toContainText('airflow')
    await confirmation.getByRole('button', { name: 'Confirm' }).click()

    await expect(page.getByText('Routing rule deleted successfully')).toBeVisible()
    expect(api.callsTo('/webapp/deleteRoutingRule')[0].body).toEqual({ name: 'airflow' })
  })

  test('disables a rule from its card without opening the editor', async ({ page, api }) => {
    await login(page)
    await page.getByRole('link', { name: 'Routing rules' }).click()

    const first = page.locator('.semi-card').filter({ hasText: 'Routing rule #1' })
    await expect(first.getByRole('switch', { name: 'Enabled' })).toBeChecked()
    await expect(first).not.toContainText('Disabled')
    await first.getByRole('switch', { name: 'Enabled' }).click()

    await expect(page.getByText('Routing rule disabled')).toBeVisible()
    expect(api.callsTo('/webapp/updateRoutingRules')[0].body).toEqual({
      name: 'airflow',
      description: routingRules[0].description,
      priority: routingRules[0].priority,
      condition: routingRules[0].condition,
      actions: routingRules[0].actions,
      enabled: false,
    })
    await expect(first.getByRole('switch', { name: 'Enabled' })).not.toBeChecked()
    await expect(first).toContainText('Disabled')
    await expect(first.locator('#description')).toBeDisabled()
  })

  test('creates a disabled rule', async ({ page, api }) => {
    await login(page)
    await page.getByRole('link', { name: 'Routing rules' }).click()

    await page.getByRole('button', { name: 'Add rule' }).click()
    const dialog = page.getByRole('dialog')
    await dialog.locator('#name').fill('dbt')
    await dialog.locator('#condition').fill('request.getHeader("X-Trino-Source") == "dbt"')
    await dialog.locator('#actions').fill('result.put("routingGroup", "etl")')
    await dialog.getByRole('switch').click()
    await dialog.locator('button', { hasText: 'Confirm' }).click()

    await expect(page.getByText('Routing rule created successfully')).toBeVisible()
    expect(api.callsTo('/webapp/createRoutingRule')[0].body).toMatchObject({ name: 'dbt', enabled: false })
  })

  test.describe('with a disabled rule', () => {
    test.use({
      mockOptions: {
        overrides: {
          '/webapp/getRoutingRules': respondWith([{ ...routingRules[0], enabled: false }, routingRules[1]]),
        },
      },
    })

    test('marks the rule and keeps it disabled when edited', async ({ page, api }) => {
      await login(page)
      await page.getByRole('link', { name: 'Routing rules' }).click()

      const first = page.locator('.semi-card').filter({ hasText: 'Routing rule #1' })
      await expect(first).toContainText('Disabled')
      await expect(first.getByRole('switch', { name: 'Enabled' })).not.toBeChecked()
      const second = page.locator('.semi-card').filter({ hasText: 'Routing rule #2' })
      await expect(second).not.toContainText('Disabled')

      await first.getByRole('button', { name: 'Edit' }).click()
      await first.locator('#description').fill('Paused airflow rule')
      await first.getByRole('button', { name: 'Save' }).click()

      await expect(page.getByText('Routing rule updated successfully')).toBeVisible()
      expect(api.callsTo('/webapp/updateRoutingRules')[0].body).toMatchObject({
        name: 'airflow',
        description: 'Paused airflow rule',
        enabled: false,
      })
      await expect(first).toContainText('Disabled')
    })

    test('enables the rule from its card', async ({ page, api }) => {
      await login(page)
      await page.getByRole('link', { name: 'Routing rules' }).click()

      const first = page.locator('.semi-card').filter({ hasText: 'Routing rule #1' })
      await first.getByRole('switch', { name: 'Enabled' }).click()

      await expect(page.getByText('Routing rule enabled')).toBeVisible()
      expect(api.callsTo('/webapp/updateRoutingRules')[0].body).toMatchObject({ name: 'airflow', enabled: true })
      await expect(first).not.toContainText('Disabled')
    })
  })

  test.describe('with rules that are not applied or fail', () => {
    test.use({
      mockOptions: {
        overrides: {
          '/webapp/getRoutingRules': respondWith([
            { ...routingRules[0], active: false, error: 'Condition is not valid MVEL' },
            { ...routingRules[1], error: 'Fails for some requests: BLOCKED' },
          ]),
        },
      },
    })

    test('marks each rule and shows the reason', async ({ page }) => {
      await login(page)
      await page.getByRole('link', { name: 'Routing rules' }).click()

      const first = page.locator('.semi-card').filter({ hasText: 'Routing rule #1' })
      await expect(first).toContainText('Not applied')
      await expect(first).toContainText('Condition is not valid MVEL')
      const second = page.locator('.semi-card').filter({ hasText: 'Routing rule #2' })
      await expect(second).toContainText('Errors')
      await expect(second).not.toContainText('Not applied')
      await expect(second).toContainText('Fails for some requests: BLOCKED')
    })
  })

  test.describe('when the rules fail to load', () => {
    test.use({
      mockOptions: {
        overrides: {
          '/webapp/getRoutingRulesLoadError': respondWith('1 routing rules are not valid'),
        },
      },
    })

    test('shows the reason on the page', async ({ page }) => {
      await login(page)
      await page.getByRole('link', { name: 'Routing rules' }).click()

      const banner = page.locator('.semi-banner').filter({ hasText: 'Routing rules are not applied.' })
      await expect(banner).toContainText('1 routing rules are not valid')
    })
  })

  test.describe('when a saved change is not applied', () => {
    const warning = "Routing rule 'airflow' was saved, but the routing rules are not applied: 1 routing rules are not valid"
    test.use({
      mockOptions: {
        overrides: {
          '/webapp/updateRoutingRules': (route) =>
            route.fulfill({
              status: 200,
              contentType: 'application/json',
              body: JSON.stringify({ code: 200, msg: warning, data: routingRules }),
            }),
        },
      },
    })

    test('shows the warning from the response', async ({ page }) => {
      await login(page)
      await page.getByRole('link', { name: 'Routing rules' }).click()

      const first = page.locator('.semi-card').filter({ hasText: 'Routing rule #1' })
      await first.getByRole('button', { name: 'Edit' }).click()
      await first.locator('#description').fill('Airflow goes to etl')
      await first.getByRole('button', { name: 'Save' }).click()

      await expect(page.getByText(warning)).toBeVisible()
      await expect(page.getByText('Routing rule updated successfully')).toHaveCount(0)
    })
  })

  test.describe('as a read-only user', () => {
    test.use({ mockOptions: { user: readOnlyUser } })

    test('offers no edit', async ({ page }) => {
      await login(page, 'reader')
      await page.getByRole('link', { name: 'Routing rules' }).click()

      await expect(page.getByText('Routing rule #1')).toBeVisible()
      await expect(page.getByRole('button', { name: 'Edit' })).toHaveCount(0)
      await expect(page.getByRole('button', { name: 'Add rule' })).toHaveCount(0)
      await expect(page.getByRole('button', { name: 'Delete' })).toHaveCount(0)
      await expect(page.getByRole('switch')).toHaveCount(0)
    })
  })

  test.describe('with an external routing service', () => {
    test.use({
      mockOptions: {
        overrides: {
          '/webapp/getRoutingRules': (route) => route.fulfill({ status: 204 }),
        },
      },
    })

    test('explains that rules are managed externally', async ({ page }) => {
      await login(page)
      await page.getByRole('link', { name: 'Routing rules' }).click()

      await expect(
        page.getByText('Routing rules are managed by an external service.')
      ).toBeVisible()
    })
  })
})
