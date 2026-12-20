/*
 * Copyright (c) 2008-present The Aspectran Project
 *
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
package com.aspectran.mybatis.test.service;

import com.aspectran.core.component.bean.annotation.Hint;
import com.aspectran.mybatis.test.dao.TestDao;
import com.aspectran.mybatis.test.model.Member;

import java.util.List;

/**
 * Helper service with hint-annotated methods for testing multi-datasource routing.
 */
public class TenantMemberService {

    private TestDao testDao;

    public TenantMemberService() {
    }

    public void setTestDao(TestDao testDao) {
        this.testDao = testDao;
    }

    public void insertUsingContext(String name, String email) {
        Member member = new Member();
        member.setName(name);
        member.setEmail(email);
        testDao.insertMember(member);
    }

    public List<Member> listUsingContext() {
        return testDao.getMemberList();
    }

    @Hint(type = "transactional", value = "target: tenantB")
    public void insertToTenantBByHint(String name, String email) {
        Member member = new Member();
        member.setName(name);
        member.setEmail(email);
        testDao.insertMember(member);
    }

    @Hint(type = "routing", value = "key: tenantA")
    public List<Member> listFromTenantAByRoutingHint() {
        return testDao.getMemberList();
    }

}
