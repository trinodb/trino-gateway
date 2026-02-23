/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.trino.gateway.ha.resource;

import com.google.common.collect.ImmutableMap;
import com.google.inject.Inject;
import io.airlift.log.Logger;
import io.trino.gateway.ha.config.HaGatewayConfiguration;
import io.trino.gateway.ha.config.RoutingRulesConfiguration;
import io.trino.gateway.ha.config.RulesType;
import io.trino.gateway.ha.domain.RoutingRule;
import io.trino.gateway.ha.router.RoutingRulesManager;
import io.trino.gateway.ha.router.RoutingRulesNotAppliedException;
import io.trino.gateway.ha.router.RoutingRulesReloadException;
import jakarta.annotation.security.RolesAllowed;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.Response.Status;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/// Routing rules for API clients, with plain JSON and HTTP status codes.
/// The web UI uses the endpoints in [GatewayWebAppResource] instead.
@Path("/gateway/routing-rules")
@Produces(MediaType.APPLICATION_JSON)
public class RoutingRulesResource
{
    private static final Logger log = Logger.get(RoutingRulesResource.class);

    private final RoutingRulesManager routingRulesManager;
    private final boolean isRulesEngineEnabled;
    private final RulesType rulesType;

    @Inject
    public RoutingRulesResource(RoutingRulesManager routingRulesManager, HaGatewayConfiguration configuration)
    {
        this.routingRulesManager = requireNonNull(routingRulesManager, "routingRulesManager is null");
        RoutingRulesConfiguration routingRules = configuration.getRoutingRules();
        this.isRulesEngineEnabled = routingRules.isRulesEngineEnabled();
        this.rulesType = routingRules.getRulesType();
    }

    @GET
    @RolesAllowed({"ADMIN", "API"})
    public Response getRoutingRules()
    {
        return unavailable().orElseGet(() -> Response.ok(routingRulesManager.getRoutingRulesWithStatus()).build());
    }

    // Authoring a routing rule is equivalent to running code in the Trino Gateway process, so all changes require ADMIN
    @POST
    @RolesAllowed("ADMIN")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response createRoutingRule(RoutingRule routingRule)
    {
        return modifyRoutingRules(() -> routingRulesManager.createRoutingRule(routingRule));
    }

    // The pattern allows rule names that contain a slash
    @PUT
    @Path("/{name: .+}")
    @RolesAllowed("ADMIN")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response updateRoutingRule(@PathParam("name") String name, RoutingRule routingRule)
    {
        return modifyRoutingRules(() -> {
            checkArgument(routingRule == null || name.equals(routingRule.name()), "Routing rule name in the path and in the body must match");
            return routingRulesManager.updateRoutingRule(routingRule);
        });
    }

    @DELETE
    @Path("/{name: .+}")
    @RolesAllowed("ADMIN")
    public Response deleteRoutingRule(@PathParam("name") String name)
    {
        return modifyRoutingRules(() -> routingRulesManager.deleteRoutingRule(name));
    }

    private Optional<Response> unavailable()
    {
        if (!isRulesEngineEnabled) {
            return Optional.of(error(Status.CONFLICT, "Routing rules engine is not enabled"));
        }
        if (rulesType == RulesType.EXTERNAL) {
            return Optional.of(error(Status.CONFLICT, "Routing rules are managed by an external service"));
        }
        return Optional.empty();
    }

    private Response modifyRoutingRules(Supplier<List<RoutingRule>> modification)
    {
        Optional<Response> unavailable = unavailable();
        if (unavailable.isPresent()) {
            return unavailable.get();
        }
        if (rulesType != RulesType.DATABASE) {
            return error(Status.CONFLICT, "Changing routing rules with the API requires rulesType DATABASE");
        }
        try {
            return Response.ok(modification.get()).build();
        }
        catch (IllegalArgumentException e) {
            return error(Status.BAD_REQUEST, e.getMessage());
        }
        catch (RoutingRulesReloadException | RoutingRulesNotAppliedException e) {
            // The change is saved, but routing does not use it yet, so this is neither a success nor a failure
            log.warn(e, "Routing rule change was saved, but is not applied");
            return error(Status.ACCEPTED, e.getMessage());
        }
        catch (RuntimeException e) {
            log.error(e, "Failed to change routing rules");
            return error(Status.INTERNAL_SERVER_ERROR, "Failed to change routing rules: " + e.getMessage());
        }
    }

    private static Response error(Status status, String message)
    {
        return Response.status(status).entity(ImmutableMap.of("message", message)).build();
    }
}
