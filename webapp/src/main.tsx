// Semi UI needs this adapter for React 19. It has to be the first import,
// before any Semi component is loaded.
import '@douyinfe/semi-ui/react19-adapter'
import React from 'react'
import ReactDOM from 'react-dom/client'
import App from './App.tsx'

// After an upgrade, the chunks of the previous build are gone, so a page that is opened for the
// first time in a tab loaded before the upgrade fails to load. Reload once to get the new build.
// The flag prevents a reload loop when a chunk is really missing.
window.addEventListener('vite:preloadError', (event) => {
  if (sessionStorage.getItem('chunk-reload') !== 'done') {
    sessionStorage.setItem('chunk-reload', 'done')
    event.preventDefault()
    window.location.reload()
  }
})

ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>,
)
