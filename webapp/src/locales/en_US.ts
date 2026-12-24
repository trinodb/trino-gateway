const en_US = {
  Error: {
    Network: "The network has wandered off, try again later",
    // A 4xx response is not an error of the gateway, so there is nothing about it in the log
    Http: (status: number) => status >= 500
      ? `The request failed with HTTP status ${status}, see the Trino Gateway log for details`
      : `The request failed with HTTP status ${status}`,
  },
  Dashboard: {
    QPH: "QPH",
    QPHTip: "The number of queries in the past hour",
    QPS: "Average QPS",
    QPSTip: "Average number of queries per second in the past hour",
    QPM: "Average QPM",
    QPMTip: "Average number of queries per minute in the past hour",
    Backends: "Backends",
    BackendsOffline: "Backends offline",
    BackendsOnline: "Backends online",
    BackendsHealthy: "Backends healthy",
    BackendsUnhealthy: "Backends unhealthy",
    StartTime: "Started at",
    Summary: "Summary",
    QueryDistribution: "Query distribution in last hour",
    QueryCount: "Query count",
    TimeZone: "Time Zone",
  },
  History: {
    RoutedToTip: "Default all",
    QueryIdTip: "Default all",
    UserTip: "The user as sent by the client. Trino Gateway does not verify it.",
  },
  Menu: {
    Header: {
      PersonalCenter: "Profile",
      Logout: "Logout"
    },
    Sider: {
      Dashboard: "Dashboard",
      Cluster: "Cluster",
      History: "History",
      RoutingRules: "Routing rules"
    }
  },
  Auth: {
    LoginTitle: "Welcome",
    tips: {
      tip1: "Sign in",
      tip2: " Trino Gateway ",
      tip3: "Account"
    },
    Username: "Username",
    Password: "Password",
    PasswordTip: "Input password",
    UsernameTip: "Input username",
    Login: "Sign in",
    OAuth2: "Sign in with external authentication",
    OAuthMethod: "External authentication",
    FormMethod: "Username & password",
    JwtMethod: "JWT authentication",
    JwtRequired: "JWT authentication is required. Provide a valid token through the configured identity proxy.",
    SelectMethod: "Select an authentication method",
    NoneAuthTip: "Password not allowed",
    LoginSuccess: "Login success",
    LoginFailed: "Sign in failed, check the username and password",
    Expiration: "Login has expired, please log in again",
    Forbidden: "You do not have permission for this action",
    LogoutSuccess: "Logout success",
  },
  Copy: {
    Success: "Copied to clipboard",
    Failed: "Copy failed, grant permission to access the clipboard",
  },
  UI: {
    Confirm: "Confirm",
    Cancel: "Cancel",
    Close: "Close",
    Create: "Create",
    Edit: "Edit",
    Delete: "Delete",
    DeleteTitle: "Are you sure you want to delete?",
    DeleteContent: "Once deleted, it cannot be recovered",
    Query: "Query",
  },
  Cluster: {
      Create: "Cluster created successfully",
      Update: "Cluster updated successfully",
      Delete: "Cluster deleted successfully",
      DeleteTitle: "Delete cluster",
      DeleteConfirm: (name: string) => `Are you sure you want to delete the cluster "${name}"?`,
      ErrorCreate: "Failed to create cluster",
      ErrorUpdate: "Failed to update cluster",
      ErrorDelete: "Failed to delete cluster",
  },
  RoutingRules: {
      Update: "Routing rule updated successfully",
      ErrorFetch: "Failed to fetch routing rules",
      Add: "Add rule",
      Create: "Routing rule created successfully",
      Delete: "Routing rule deleted successfully",
      DeleteConfirm: "Delete this routing rule?",
      ActionsHint: "One MVEL action per line",
      NotApplied: "Not applied",
      Errors: "Errors",
      Enabled: "Enabled",
      Disabled: "Disabled",
      EnableSuccess: "Routing rule enabled",
      DisableSuccess: "Routing rule disabled",
      LoadError: "Routing rules are not applied. Routing uses the rules that last loaded successfully on this Trino Gateway instance.",  },
};

type DeepPartial<T> = T extends object
  ? {
    [P in keyof T]?: DeepPartial<T[P]>;
  }
  : T;

export type LocaleType = typeof en_US;
export type PartialLocaleType = DeepPartial<typeof en_US>;

export default en_US;
