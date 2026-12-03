package io.manulattice;

import io.manulattice.identity.InstallationCommand;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class ManuLattice {
    public static void main(String[] args) {
        if (args.length > 0 && ("migrate".equals(args[0]) || "bootstrap".equals(args[0]))) {
            InstallationCommand.run(args);
            return;
        }
        SpringApplication.run(ManuLattice.class, args);
    }
}
