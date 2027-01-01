import { useCallback, useEffect, useRef, useState } from "react";
import {
  AUTO_RELOAD_OFF,
  AUTO_RELOAD_OPTIONS,
  AutoReloadOption,
  readAutoReloadInterval,
  startAutoReloadLoop,
  writeAutoReloadInterval,
} from "../utils/auto-reload";

export function useAutoReload(
  storageKey: string,
  onReload: () => Promise<unknown> | void,
  options: readonly AutoReloadOption[] = AUTO_RELOAD_OPTIONS,
  defaultIntervalMilliseconds: number = AUTO_RELOAD_OFF,
) {
  const [intervalMilliseconds, setIntervalMilliseconds] = useState<number>(() =>
    readAutoReloadInterval(storageKey, undefined, options, defaultIntervalMilliseconds),
  );
  const intervalMillisecondsRef = useRef(intervalMilliseconds);
  intervalMillisecondsRef.current = intervalMilliseconds;
  const onReloadRef = useRef(onReload);
  onReloadRef.current = onReload;

  const updateIntervalMilliseconds = useCallback(
    (nextValue: number) => {
      const normalized = options.some((option) => option.value === nextValue)
        ? nextValue
        : defaultIntervalMilliseconds;
      const shouldReloadImmediately = normalized > 0 && normalized !== intervalMillisecondsRef.current;
      intervalMillisecondsRef.current = normalized;
      writeAutoReloadInterval(storageKey, normalized);
      setIntervalMilliseconds(normalized);
      if (shouldReloadImmediately) {
        void onReloadRef.current();
      }
    },
    [storageKey, options, defaultIntervalMilliseconds],
  );

  useEffect(() => {
    return startAutoReloadLoop({
      intervalMilliseconds,
      onReload: () => onReloadRef.current(),
    });
  }, [intervalMilliseconds]);

  return { intervalMilliseconds, updateIntervalMilliseconds };
}
