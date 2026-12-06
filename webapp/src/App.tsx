import "./styles/globals.scss";
import { ErrorBoundary } from './components/error';
import {
  HashRouter as Router,
  Routes,
  Route,
  Navigate
} from "react-router-dom";
import { Login } from './components/login';
import { RootLayout as Layout } from './components/layout';
import { hasPagePermission, routers } from './router';
import { Empty, LocaleProvider, Spin } from '@douyinfe/semi-ui';
import { getSemiLang } from './locales';
import { useAccessStore, useConfigStore } from './store';
import { Suspense, useEffect } from 'react';
import { getCSSVar } from './utils/utils';
import { IllustrationIdle, IllustrationIdleDark } from '@douyinfe/semi-illustrations';
import { fetchTokenApi, loginTypeApi } from './api/webapp/login';
import Cookies from 'js-cookie';
import { TimezoneProvider } from "./components/timezone";

function App() {
  return (
    <>
      <ErrorBoundary>
        <LocaleProvider locale={getSemiLang()}>
          <TimezoneProvider>
            <Router>
              <Screen />
            </Router>
          </TimezoneProvider>
        </LocaleProvider >
      </ErrorBoundary>
    </>
  )
}

function Screen() {
  useSwitchTheme()
  const access = useAccessStore();
  const updateToken = useAccessStore(state => state.updateToken);
  useEffect(() => {
    // Prevent multiple initialization runs
    if (useAccessStore.getState().token) {
      return;
    }

    // Conditionally use JWT server API or cookie based on authentication type
    const initializeToken = async () => {
      try {
        const authTypes = await loginTypeApi();
        let token: string | undefined;

        if (authTypes.includes('jwt')) {
          try {
            token = await fetchTokenApi();
          } catch (error) {
            console.error('Error retrieving the upstream JWT:', error);
          }
        }

        if (!token) {
          token = Cookies.get('token');
        }

        if (token) {
          updateToken(token);
          Cookies.remove('token');
        }
      } catch (error) {
        console.error('🔍 Error during token initialization:', error);
      }
    };

    initializeToken();
  }, [updateToken]);
  return (
    <>
      {access.isAuthorized() ? (
        <Layout>
          <Suspense fallback={<Spin size="large" style={{ margin: '100px' }} />}>
            <Routes>
              {routers.flatMap(router => {
                return hasPagePermission(router, access) ? [<Route {...router.routeProps} key={router.itemKey} />] : [];
              })}
              {/* Landing page */}
              <Route path="/" element={<Navigate to="/dashboard" />} />
              {/* Default page */}
              <Route path="*" element={<Home />} key={"*"} />
            </Routes>
          </Suspense>
        </Layout>
      ) : (
        <>
          <Login />
        </>
      )}
    </>
  );
}

function Home() {
  const access = useAccessStore();
  return (
    <div style={{ margin: '100px' }}>
      <Empty
        image={<IllustrationIdle style={{ width: 250, height: 250 }} />}
        darkModeImage={<IllustrationIdleDark style={{ width: 250, height: 250 }} />}
        description={`Welcome, ${access.userName} 🌻🌻🌻`}
        style={{ fontSize: '22px' }}
      />
    </div>
  )
}

function useSwitchTheme() {
  const config = useConfigStore();

  useEffect(() => {
    document.body.classList.remove("light");
    document.body.classList.remove("dark");

    if (config.theme === "dark") {
      document.body.classList.add("dark");
      document.body.setAttribute("theme-mode", "dark");
    } else if (config.theme === "light") {
      document.body.classList.add("light");
      document.body.removeAttribute("theme-mode");
    }

    const metaDescriptionDark = document.querySelector(
      'meta[name="theme-color"][media*="dark"]',
    );
    const metaDescriptionLight = document.querySelector(
      'meta[name="theme-color"][media*="light"]',
    );

    if (config.theme === "auto") {
      metaDescriptionDark?.setAttribute("content", "#151515");
      metaDescriptionLight?.setAttribute("content", "#fafafa");

      if (window.matchMedia("(prefers-color-scheme: dark)").matches) {
        document.body.setAttribute("theme-mode", "dark");
      } else {
        document.body.removeAttribute("theme-mode");
      }
    } else {
      const themeColor = getCSSVar("--theme-color");
      metaDescriptionDark?.setAttribute("content", themeColor);
      metaDescriptionLight?.setAttribute("content", themeColor);
    }
  }, [config.theme]);
}

export default App
