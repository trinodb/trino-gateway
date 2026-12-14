import {api} from "../base";
import {RoutingRulesData} from "../../types/routing-rules";

// Returned in msg when a change is saved and applied; any other msg is a warning
export const ROUTING_RULES_SAVED = "Successful.";

export interface RoutingRulesChange {
    data: RoutingRulesData[];
    msg: string;
}

export async function routingRulesApi(): Promise<any> {
        const response = await api.get('/webapp/getRoutingRules');
        return response;
}

export async function routingRulesLoadErrorApi(): Promise<string | null> {
    return (await api.get('/webapp/getRoutingRulesLoadError')) ?? null;
}

export async function updateRoutingRulesApi(body: RoutingRulesData): Promise<RoutingRulesChange> {
    return api.postResult('/webapp/updateRoutingRules', body)
}

export async function createRoutingRuleApi(body: RoutingRulesData): Promise<RoutingRulesChange> {
    return api.postResult('/webapp/createRoutingRule', body)
}

export async function deleteRoutingRuleApi(name: string): Promise<RoutingRulesChange> {
    return api.postResult('/webapp/deleteRoutingRule', {name})
}
