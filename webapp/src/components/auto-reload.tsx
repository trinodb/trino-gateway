import { Button, Select, Tooltip } from "@douyinfe/semi-ui";
import { IconRefresh } from "@douyinfe/semi-icons";
import Locale from "../locales";
import { AUTO_RELOAD_OPTIONS, AutoReloadOption } from "../utils/auto-reload";

interface AutoReloadSelectorProps {
  intervalMilliseconds: number;
  onChange: (intervalMilliseconds: number) => void;
  onRefresh?: () => void;
  options?: readonly AutoReloadOption[];
}

export function AutoReloadSelector({
  intervalMilliseconds,
  onChange,
  onRefresh,
  options = AUTO_RELOAD_OPTIONS,
}: AutoReloadSelectorProps) {
  return (
    <div style={{ display: 'inline-flex', alignItems: 'center', gap: 4 }}>
      {onRefresh && (
        <Tooltip content={Locale.UI.RefreshNow} position="top">
          <Button
            icon={<IconRefresh />}
            theme="borderless"
            aria-label={Locale.UI.RefreshNow}
            onClick={onRefresh}
          />
        </Tooltip>
      )}
      <Select
        insetLabel={Locale.UI.AutoReload}
        aria-label={Locale.UI.AutoReload}
        value={intervalMilliseconds}
        onChange={(value) => onChange(Number(value))}
        optionList={options.map((option) => ({ label: option.label, value: option.value }))}
        style={{ minWidth: 165 }}
      />
    </div>
  );
}
