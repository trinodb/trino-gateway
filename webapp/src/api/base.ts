import { useAccessStore } from "../store";
import Locale, { getServerLang } from "../locales";
import { Toast } from "@douyinfe/semi-ui";
import { isTokenExpired } from "../utils/session";

export class ClientApi {
  async get(url: string, params: Record<string, any> = {}): Promise<any> {
    this.validateTokenBeforeRequest(url);
    let queryString = "";
    if (Object.keys(params).length > 0) {
      queryString = "?" + new URLSearchParams(params).toString();
    }
    const res: Response = await this.request(
      this.path(url + queryString),
      {
        headers: getHeaders(),
        method: "GET"
      });
    if (res.status === 401) {
      this.authErrorHandler()
    }
    else if (res.status === 403) {
      // Only a user who lacks the role gets a body with code 403. A failed
      // authentication also returns 403, without the body, and logs out.
      const resJson = await res.json().catch(() => ({}));
      if (resJson.code === 403) {
        this.forbiddenErrorHandler()
      }
      else {
        this.authErrorHandler()
      }
    }
    else if (res.status === 204) {
      // handle the case of Response.Status.NO_CONTENT when External Routing Service is used
      return { isExternalRouting: true };
    }
    else if (res.status !== 200) {
      await this.httpErrorHandler(res);
    }
    const resJson = await res.json();
    if (resJson.code === 401) {
      this.authErrorHandler()
    } else if (resJson.code === 403) {
      this.forbiddenErrorHandler()
    } else if (resJson.code !== 200) {
      Toast.error({
        content: resJson.msg,
        duration: 5,
        theme: "light"
      });
      throw new Error(resJson.msg);
    }
    return resJson.data;
  }

  async post(url: string, body: Record<string, any> = {}): Promise<any> {
    return (await this.postResult(url, body)).data;
  }

  // Like post, but also returns msg, which can carry a warning for a request that succeeded
  async postResult(url: string, body: Record<string, any> = {}): Promise<{ data: any, msg: string }> {
    this.validateTokenBeforeRequest(url);
    const res: Response = await this.request(
      this.path(url),
      {
        body: JSON.stringify(body),
        headers: {
          "Content-Type": "application/json",
          ...getHeaders()
        },
        method: "POST"
      });
    if ((res.status === 401 || res.status === 403) && url === '/login') {
      // A failed login is not an expired session, so show the message from the server
      await this.httpErrorHandler(res, Locale.Auth.LoginFailed);
    }
    else if (res.status === 401) {
      this.authErrorHandler()
    }
    else if (res.status === 403) {
      const resJson = await res.json().catch(() => ({}));
      if (resJson.code === 403) {
        this.forbiddenErrorHandler()
      }
      else {
        this.authErrorHandler()
      }
    }
    else if (res.status !== 200) {
      await this.httpErrorHandler(res);
    }
    const resJson = await res.json();
    if (resJson.code === 401) {
      this.authErrorHandler()
    } else if (resJson.code === 403) {
      this.forbiddenErrorHandler()
    } else if (resJson.code !== 200) {
      Toast.error({
        content: resJson.msg,
        duration: 5,
        theme: "light"
      });
      throw new Error(resJson.msg);
    }
    return { data: resJson.data, msg: resJson.msg };
  }

  async postForm(url: string, formData: FormData = new FormData()): Promise<any> {
    this.validateTokenBeforeRequest(url);
    const res: Response = await this.request(
      this.path(url),
      {
        body: formData,
        headers: getHeaders(),
        method: "POST",
        redirect: "follow"
      });
    if (res.status !== 200) {
      await this.httpErrorHandler(res);
    }
    const resJson = await res.json();
    if (resJson.code !== 200) {
      Toast.error({
        content: resJson.msg,
        duration: 5,
        theme: "light"
      });
      throw new Error(resJson.msg);
    }
    return resJson.data;
  }

  // Logs the user out instead of sending a request with an expired token
  private validateTokenBeforeRequest(url: string): void {
    if (url === '/login' || url === '/loginType') {
      return;
    }
    const accessStore = useAccessStore.getState();
    if (accessStore.token && isTokenExpired(accessStore.token)) {
      this.authErrorHandler();
    }
  }

  path(path: string): string {
    const proxyPath = import.meta.env.VITE_PROXY_PATH;
    return [proxyPath, path].join("");
  }

  authErrorHandler(): void {
    Toast.error({
      content: Locale.Auth.Expiration,
      duration: 5,
      theme: "light"
    });
    const accessStore = useAccessStore.getState();
    accessStore.updateToken("");
    throw new Error(Locale.Auth.Expiration);
  }
  // The user is logged in, but lacks the role for the request, so the session is kept
  forbiddenErrorHandler(): void {
    Toast.error({
      content: Locale.Auth.Forbidden,
      duration: 5,
      theme: "light"
    });
    throw new Error(Locale.Auth.Forbidden);
  }
  // The server only sends a message for the errors it handles. For others, such as an
  // unhandled exception, the status tells more than a message about the network.
  private async httpErrorHandler(res: Response, fallback = Locale.Error.Http(res.status)): Promise<never> {
    const resJson = await res.json().catch(() => ({}));
    return this.serverErrorHandler(resJson.msg || fallback);
  }

  // fetch only rejects when no response arrives, for example when the server is down
  private async request(url: string, init: Parameters<typeof fetch>[1]): Promise<Response> {
    try {
      return await fetch(url, init);
    }
    catch {
      return this.serverErrorHandler(Locale.Error.Network);
    }
  }

  serverErrorHandler(msg: string): never {
    Toast.error({
      content: msg,
      duration: 5,
      theme: "light"
    });
    throw new Error(msg);
  }
}

export const api = new ClientApi();

export function getHeaders(): Record<string, string> {
  const accessStore = useAccessStore.getState();
  const headers: Record<string, string> = {
    "x-requested-with": "XMLHttpRequest",
    "Content-Language": getServerLang(),
  };

  const makeBearer = (token: string) => `Bearer ${token.trim()}`;
  const validString = (x: string) => x && x.length > 0;

  if (validString(accessStore.token)) {
    headers.Authorization = makeBearer(accessStore.token);
  }

  return headers;
}
