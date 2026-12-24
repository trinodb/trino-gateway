export interface AutoReloadOption {
  label: string;
  value: number;
}

export const AUTO_RELOAD_OFF = 0;

export const AUTO_RELOAD_OPTIONS: readonly AutoReloadOption[] = [
  { label: 'Off', value: AUTO_RELOAD_OFF },
  { label: '1s', value: 1000 },
  { label: '5s', value: 5000 },
  { label: '30s', value: 30000 },
  { label: '1m', value: 60000 },
  { label: '5m', value: 300000 },
];

export function parseAutoReloadInterval(
  rawValue: string | null,
  options: readonly AutoReloadOption[] = AUTO_RELOAD_OPTIONS,
  fallback: number = AUTO_RELOAD_OFF,
): number {
  if (rawValue === null || rawValue.trim() === '') {
    return fallback;
  }
  const parsed = Number(rawValue);
  if (!Number.isFinite(parsed)) {
    return fallback;
  }
  return options.some((option) => option.value === parsed) ? parsed : fallback;
}

export function readAutoReloadInterval(
  storageKey: string,
  storage?: Pick<Storage, 'getItem'>,
  options: readonly AutoReloadOption[] = AUTO_RELOAD_OPTIONS,
  fallback: number = AUTO_RELOAD_OFF,
): number {
  try {
    const targetStorage = storage ?? (typeof localStorage !== 'undefined' ? localStorage : undefined);
    if (!targetStorage) {
      return fallback;
    }
    return parseAutoReloadInterval(targetStorage.getItem(storageKey), options, fallback);
  } catch {
    return fallback;
  }
}

export function writeAutoReloadInterval(
  storageKey: string,
  intervalMilliseconds: number,
  storage?: Pick<Storage, 'setItem'>,
): void {
  try {
    const targetStorage = storage ?? (typeof localStorage !== 'undefined' ? localStorage : undefined);
    targetStorage?.setItem(storageKey, String(intervalMilliseconds));
  } catch {
    // Ignore storage failures such as private browsing restrictions or quota limits
  }
}

export interface AutoReloadLoopOptions {
  intervalMilliseconds: number;
  onReload: () => Promise<unknown> | void;
  isHidden?: () => boolean;
  subscribeVisibilityChange?: (listener: () => void) => () => void;
  setIntervalFunction?: (handler: () => void, timeout: number) => ReturnType<typeof setInterval>;
  clearIntervalFunction?: (handle: ReturnType<typeof setInterval>) => void;
}

function defaultIsHidden(): boolean {
  return typeof document !== 'undefined' && document.visibilityState === 'hidden';
}

function defaultSubscribeVisibilityChange(listener: () => void): () => void {
  if (typeof document === 'undefined' || typeof document.addEventListener !== 'function') {
    return () => {};
  }
  document.addEventListener('visibilitychange', listener);
  return () => {
    document.removeEventListener('visibilitychange', listener);
  };
}

export function startAutoReloadLoop({
  intervalMilliseconds,
  onReload,
  isHidden = defaultIsHidden,
  subscribeVisibilityChange = defaultSubscribeVisibilityChange,
  setIntervalFunction = setInterval,
  clearIntervalFunction = clearInterval,
}: AutoReloadLoopOptions): () => void {
  if (intervalMilliseconds <= 0) {
    return () => {};
  }

  let disposed = false;
  let inFlight = false;

  const triggerReload = () => {
    if (disposed || inFlight || isHidden()) {
      return;
    }
    inFlight = true;
    Promise.resolve()
      .then(() => onReload())
      .catch(() => {})
      .finally(() => {
        inFlight = false;
      });
  };

  const timer = setIntervalFunction(triggerReload, intervalMilliseconds);
  const unsubscribeVisibility = subscribeVisibilityChange(() => {
    if (!isHidden()) {
      triggerReload();
    }
  });

  return () => {
    disposed = true;
    clearIntervalFunction(timer);
    unsubscribeVisibility();
  };
}
