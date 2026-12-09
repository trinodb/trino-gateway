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
package io.trino.gateway.ha.config;

/// Specifies the sources of routing rules in the Trino Gateway's routing rules engine.
///
/// By default, requests are routed based on the `X-Trino-Routing-Group` header,
/// or to the default routing group (adhoc) if the header is absent.
///
/// Routing rules can be defined in three ways:
///
/// - **FILE:** Rules are specified in a configuration file.
/// - **EXTERNAL:** Rules are fetched from an external service via an HTTP POST request.
/// - **DATABASE:** Rules are stored in the gateway database's `routing_rules` table.
public enum RulesType
{
    /// Routing rules defined in a configuration file.
    FILE,

    /// Routing rules obtained from an external service.
    /// The service URL can implement dynamic rule changes.
    EXTERNAL,

    /// Routing rules stored in the database (PostgreSQL, MySQL, or Oracle).
    /// Provides persistent storage across pod restarts.
    DATABASE,
}
