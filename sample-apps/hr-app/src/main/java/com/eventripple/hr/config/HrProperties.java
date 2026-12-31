package com.eventripple.hr.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "hr")
public class HrProperties {

    private BootstrapApprover bootstrapApprover = new BootstrapApprover();

    public BootstrapApprover getBootstrapApprover() {
        return bootstrapApprover;
    }

    public void setBootstrapApprover(BootstrapApprover bootstrapApprover) {
        this.bootstrapApprover = bootstrapApprover;
    }

    public static class BootstrapApprover {
        private String email = "";
        private String name = "HR Approver";
        private String password = "";

        public String getEmail() {
            return email;
        }

        public void setEmail(String email) {
            this.email = email;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }
    }
}
