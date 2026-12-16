import React from 'react';
import { createRoot } from 'react-dom/client';
import { api } from './api';
import { AppProvider } from './context';
import { App } from './App';

class ErrorBoundary extends React.Component<{ children: React.ReactNode }, { error: Error | null }> {
  state = { error: null as Error | null };
  static getDerivedStateFromError(error: Error) { return { error }; }
  render() {
    if (this.state.error)
      return (
        <div className="fatal">
          <h1>Something went wrong</h1>
          <p>Your data is safe in the local database. Reload the window to continue.</p>
          <pre>{this.state.error.message}</pre>
          <button className="btn btn-primary" onClick={() => location.reload()}>Reload</button>
        </div>
      );
    return this.props.children;
  }
}

api.getAppSettings().then((settings) => {
  createRoot(document.getElementById('root')!).render(
    <ErrorBoundary>
      <AppProvider initialSettings={settings}>
        <App />
      </AppProvider>
    </ErrorBoundary>
  );
});
