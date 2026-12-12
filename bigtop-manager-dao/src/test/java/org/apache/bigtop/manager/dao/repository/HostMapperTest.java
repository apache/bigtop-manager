/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *    https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.bigtop.manager.dao.repository;

import org.apache.bigtop.manager.dao.po.HostPO;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.Configuration;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.InputStream;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HostMapperTest {

    @ParameterizedTest
    @CsvSource({"mysql, `desc`", "postgresql, '\"desc\"'"})
    void updatesOnlySubmittedFieldsAndIncludesNullsWhenReplacingCredentials(String dialect, String descriptionColumn)
            throws Exception {
        Configuration configuration = new Configuration();
        configuration.setDatabaseId(dialect);
        String mapper = "mapper/" + dialect + "/HostMapper.xml";
        try (InputStream input = Resources.getResourceAsStream(mapper)) {
            new XMLMapperBuilder(input, configuration, mapper, configuration.getSqlFragments()).parse();
        }

        MappedStatement update = configuration.getMappedStatement(HostDao.class.getName() + ".updateHost");
        HostPO changes = new HostPO();
        changes.setId(1L);
        changes.setDesc("");
        changes.setSshKeyPassword("test-passphrase");
        assertEquals(
                "update host SET " + descriptionColumn + " = ?, update_time = ? where id = ?", sql(update, changes));

        changes.setSshKeyPassword(null);
        changes.setDesc(null);
        changes.setAuthType(3);
        assertEquals(
                "update host SET auth_type = ?, ssh_password = ?, ssh_key_string = ?, ssh_key_filename = ?, "
                        + "ssh_key_password = ?, update_time = ? where id = ?",
                sql(update, changes));
    }

    private String sql(MappedStatement update, HostPO changes) {
        return update.getBoundSql(Map.of("changes", changes))
                .getSql()
                .replaceAll("\\s+", " ")
                .trim();
    }
}
