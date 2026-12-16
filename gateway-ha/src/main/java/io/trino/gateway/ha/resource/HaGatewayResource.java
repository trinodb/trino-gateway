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

import com.google.inject.Inject;
import io.trino.gateway.ha.config.ProxyBackendConfiguration;
import io.trino.gateway.ha.router.BackendLifecycleManager;
import jakarta.annotation.security.RolesAllowed;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import static java.util.Objects.requireNonNull;

@RolesAllowed("API")
@Path("gateway/backend/modify")
@Produces(MediaType.APPLICATION_JSON)
public class HaGatewayResource
{
    private final BackendLifecycleManager backendLifecycleManager;

    @Inject
    public HaGatewayResource(BackendLifecycleManager backendLifecycleManager)
    {
        this.backendLifecycleManager = requireNonNull(backendLifecycleManager, "backendLifecycleManager is null");
    }

    @Path("/add")
    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    public Response addBackend(ProxyBackendConfiguration backend)
    {
        ProxyBackendConfiguration updatedBackend = backendLifecycleManager.addBackend(backend);
        return Response.ok(updatedBackend).build();
    }

    @Path("/update")
    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    public Response updateBackend(ProxyBackendConfiguration backend)
    {
        ProxyBackendConfiguration updatedBackend = backendLifecycleManager.updateBackend(backend);
        return Response.ok(updatedBackend).build();
    }

    @Path("/delete")
    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    public Response removeBackend(String name)
    {
        backendLifecycleManager.deleteBackend(name);
        return Response.ok().build();
    }
}
