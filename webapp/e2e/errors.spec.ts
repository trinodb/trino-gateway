import { Route } from '@playwright/test'
import { expect, login, test } from './fixtures'

// The browser logs the failed response as a console error
function removeExpectedError(browserErrors: string[], text: string) {
  const expectedError = browserErrors.findIndex((error) => error.includes(text))
  expect(expectedError).toBeGreaterThanOrEqual(0)
  browserErrors.splice(expectedError, 1)
}

test.describe('errors', () => {
  test.describe('when the server fails without a message', () => {
    test.use({ mockOptions: { overrides: { '/webapp/getAllBackends': (route: Route) => route.fulfill({ status: 500, body: '' }) } } })

    test('shows the HTTP status', async ({ page, browserErrors }) => {
      await login(page)
      await page.getByRole('link', { name: 'Cluster' }).click()

      await expect(page.getByText('The request failed with HTTP status 500, see the Trino Gateway log for details')).toBeVisible()
      await expect(page.getByText('The network has wandered off, try again later')).toHaveCount(0)

      removeExpectedError(browserErrors, 'status of 500')
    })
  })

  test.describe('when a GET request fails without a message', () => {
    test.use({ mockOptions: { overrides: { '/webapp/getRoutingRules': (route: Route) => route.fulfill({ status: 502, body: '<html>Bad Gateway</html>' }) } } })

    test('shows the HTTP status', async ({ page, browserErrors }) => {
      await login(page)
      await page.getByRole('link', { name: 'Routing rules' }).click()

      await expect(page.getByText('The request failed with HTTP status 502, see the Trino Gateway log for details')).toBeVisible()

      removeExpectedError(browserErrors, 'status of 502')
    })
  })

  test.describe('when a request is rejected without a message', () => {
    test.use({ mockOptions: { overrides: { '/webapp/getAllBackends': (route: Route) => route.fulfill({ status: 404, body: '' }) } } })

    test('shows the HTTP status without pointing to the log', async ({ page, browserErrors }) => {
      await login(page)
      await page.getByRole('link', { name: 'Cluster' }).click()

      await expect(page.getByText('The request failed with HTTP status 404', { exact: true })).toBeVisible()

      removeExpectedError(browserErrors, 'status of 404')
    })
  })

  test.describe('when the server fails with a message', () => {
    test.use({
      mockOptions: {
        overrides: {
          '/webapp/getAllBackends': (route: Route) => route.fulfill({
            status: 500,
            contentType: 'application/json',
            body: JSON.stringify({ code: 500, msg: 'Database is not initialized', data: null }),
          }),
        },
      },
    })

    test('shows the message from the server', async ({ page, browserErrors }) => {
      await login(page)
      await page.getByRole('link', { name: 'Cluster' }).click()

      await expect(page.getByText('Database is not initialized')).toBeVisible()

      removeExpectedError(browserErrors, 'status of 500')
    })
  })

  test.describe('when no response arrives', () => {
    test.use({ mockOptions: { overrides: { '/webapp/getAllBackends': (route: Route) => route.abort('connectionrefused') } } })

    test('shows the network error', async ({ page, browserErrors }) => {
      await login(page)
      await page.getByRole('link', { name: 'Cluster' }).click()

      await expect(page.getByText('The network has wandered off, try again later')).toBeVisible()

      removeExpectedError(browserErrors, 'ERR_CONNECTION_REFUSED')
    })
  })
})
