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
package io.trino.gateway.ha.security;

import com.google.common.reflect.ClassPath;
import jakarta.annotation.security.RolesAllowed;
import jakarta.ws.rs.HttpMethod;
import jakarta.ws.rs.Path;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.util.Arrays;
import java.util.Objects;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;

final class TestResourceSecurityDynamicFeature
{
    @Test
    void testOnlyKnownResourceMethodsAreAnonymous()
            throws IOException
    {
        // ResourceSecurityDynamicFeature serves a resource method in io.trino.gateway without
        // authentication when neither the method nor its class has @RolesAllowed. Adding a method
        // here makes it public, so add @RolesAllowed to new resources instead.
        URL mainClasses = ResourceSecurityDynamicFeature.class.getProtectionDomain().getCodeSource().getLocation();
        assertThat(ClassPath.from(ResourceSecurityDynamicFeature.class.getClassLoader())
                .getTopLevelClassesRecursive("io.trino.gateway").stream()
                .map(ClassPath.ClassInfo::load)
                .filter(clazz -> Objects.equals(clazz.getProtectionDomain().getCodeSource().getLocation(), mainClasses))
                .filter(clazz -> clazz.isAnnotationPresent(Path.class) && !clazz.isAnnotationPresent(RolesAllowed.class))
                .flatMap(clazz -> Arrays.stream(clazz.getDeclaredMethods()))
                .filter(TestResourceSecurityDynamicFeature::isResourceMethod)
                .filter(method -> !method.isAnnotationPresent(RolesAllowed.class))
                .map(method -> method.getDeclaringClass().getSimpleName() + "." + method.getName())
                .collect(toImmutableList()))
                .containsExactlyInAnyOrder(
                        "GatewayHealthCheckResource.liveness",
                        "GatewayHealthCheckResource.readiness",
                        "GatewayViewResource.getIndex",
                        "LoginResource.callback",
                        "LoginResource.getRoot",
                        "LoginResource.login",
                        "LoginResource.loginType",
                        "LoginResource.processRESTLogin",
                        "LoginResource.processRESTLogout",
                        "LoginResource.token",
                        "PublicResource.getAllBackends",
                        "PublicResource.getBackend",
                        "PublicResource.getBackendState",
                        "RouteToBackendResource.deleteHandler",
                        "RouteToBackendResource.getHandler",
                        "RouteToBackendResource.headHandler",
                        "RouteToBackendResource.postHandler",
                        "RouteToBackendResource.putHandler",
                        "WebUIStaticResource.getAssetsFile",
                        "WebUIStaticResource.getLogo");
    }

    private static boolean isResourceMethod(Method method)
    {
        return Modifier.isPublic(method.getModifiers())
                && (method.isAnnotationPresent(Path.class)
                || Arrays.stream(method.getAnnotations()).anyMatch(annotation -> annotation.annotationType().isAnnotationPresent(HttpMethod.class)));
    }
}
