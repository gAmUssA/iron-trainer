import { Component, lazy, Suspense, useEffect, useState, type ComponentType, type ReactNode } from "react";

const RELOADED_KEY = "iron-trainer.chunk-reloaded";
const PROBE_TIMEOUT_MS = 10_000;

class ChunkLoadError extends Error {}

/** React.lazy for a named export, plus `prefetch`. An import failure is tagged so
 * LazyBoundary can tell a missing chunk from a render bug. */
export function lazyChunk<P extends object>(load: () => Promise<ComponentType<P>>) {
  let loaded: ComponentType<P> | null = null;
  const prefetch = async () => {
    loaded = await load();
  };
  const OnDemand = lazy(() =>
    load().then(
      (component) => ({ default: component as ComponentType<object> }),
      (e) => {
        throw new ChunkLoadError(String(e));
      },
    ),
  );
  function Chunk(props: P) {
    // lazy() suspends even for loaded code, which holds the placeholder for 300 ms.
    // Chosen once per mount so the view never remounts.
    const [Ready] = useState(() => loaded);
    // Not cleared by a prefetch, which could re-arm the reload for a missing chunk.
    useEffect(clearReloaded, []);
    return Ready ? <Ready {...props} /> : <OnDemand {...props} />;
  }
  return Object.assign(Chunk, { prefetch });
}

function clearReloaded() {
  try {
    sessionStorage.removeItem(RELOADED_KEY);
  } catch {
    /* storage blocked: there is no reload flag to clear */
  }
}

/** Reloads to pick up a new deploy, at most once until a chunk loads again.
 * Resolves false when it did not reload. */
async function reloadOnce(stillShown: () => boolean): Promise<boolean> {
  try {
    if (sessionStorage.getItem(RELOADED_KEY)) return false;
    // Reloading while the server is unreachable would swap the app for the
    // browser's error page, so check that the shell can be fetched first.
    const shell = await fetch("/", { cache: "no-store", signal: AbortSignal.timeout(PROBE_TIMEOUT_MS) });
    // The visitor may have moved on to a form elsewhere while the check ran.
    if (!shell.ok || !stillShown()) return false;
    sessionStorage.setItem(RELOADED_KEY, "1");
  } catch {
    return false;
  }
  window.location.reload();
  return true;
}

export function TabLoading() {
  return <div className="tab-loading muted" role="status">Loading…</div>;
}

interface Props {
  children: ReactNode;
  /** Shown while the chunk loads; must hold the layout the content will take. */
  fallback?: ReactNode;
}
interface State {
  error: unknown;
  recovering: boolean;
}

/** Suspense plus recovery for a chunk that fails to load: after a deploy the
 * old chunk names 404, and offline nothing loads at all. */
export class LazyBoundary extends Component<Props, State> {
  state: State = { error: null, recovering: false };
  private mounted = false;

  static getDerivedStateFromError(error: unknown): State {
    return { error, recovering: error instanceof ChunkLoadError };
  }

  componentDidMount() {
    this.mounted = true;
  }

  componentWillUnmount() {
    this.mounted = false;
  }

  componentDidCatch(error: unknown) {
    if (!(error instanceof ChunkLoadError)) return;
    void reloadOnce(() => this.mounted).then((reloading) => {
      if (!reloading && this.mounted) this.setState({ recovering: false });
    });
  }

  render() {
    const { error, recovering } = this.state;
    const fallback = this.props.fallback ?? <TabLoading />;
    if (error == null) return <Suspense fallback={fallback}>{this.props.children}</Suspense>;
    // Render bugs keep their existing behaviour; only chunk failures are handled here.
    if (!(error instanceof ChunkLoadError)) throw error;
    if (recovering) return fallback;
    return (
      <div className="card error" role="alert">
        <p>This section could not be loaded. Check your connection, then reload the page.</p>
        <button className="btn tiny" style={{ marginTop: 10 }} onClick={() => window.location.reload()}>
          Reload
        </button>
      </div>
    );
  }
}
