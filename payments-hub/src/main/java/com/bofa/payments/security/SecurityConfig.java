package com.bofa.payments.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityConfigurerAdapter;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Configuration
@EnableWebSecurity
public class SecurityConfig extends WebSecurityConfigurerAdapter {

    private static final Pattern HASHED = Pattern.compile("^\\{(?!noop})[A-Za-z0-9@_-]+}.+");

    private final UserDirectoryProperties directory;
    private final Environment environment;

    public SecurityConfig(UserDirectoryProperties directory, Environment environment) {
        this.directory = directory;
        this.environment = environment;
    }

    @Override
    protected void configure(HttpSecurity http) throws Exception {
        http
            .csrf().disable()
            .headers().frameOptions().sameOrigin()
            .and()
            .sessionManagement().sessionCreationPolicy(SessionCreationPolicy.STATELESS)
            .and()
            .authorizeRequests()
                .antMatchers("/actuator/**", "/h2-console/**").permitAll()
                .antMatchers("/swagger-ui.html", "/swagger-resources/**", "/v2/api-docs", "/webjars/**").permitAll()
                .antMatchers("/__stub/**").permitAll()
                .antMatchers("/api/v1/payments/ops/**").hasRole("OPS")
                .anyRequest().authenticated()
            .and()
            .httpBasic().realmName("bofa");
    }

    @Bean
    @Override
    public UserDetailsService userDetailsService() {
        Map<String, String> passwordHashes = passwordHashes();
        return username -> directory.getUsers().stream()
                .filter(u -> u.getUsername().equalsIgnoreCase(username))
                .findFirst()
                .map(u -> new BofaUser(u.getUsername(), passwordHashes.get(u.getUsername()), u.getRole(), u.getCif()))
                .orElseThrow(() -> new UsernameNotFoundException(username));
    }

    /**
     * Resolves each user's stored hash at start-up and refuses to start on an empty directory or a
     * password that is missing, plain text or {@code {noop}}. Only the local profile may leave
     * passwords out and take one throwaway value from {@code boa.security.local-password}.
     */
    private Map<String, String> passwordHashes() {
        List<UserDirectoryProperties.Entry> users = directory.getUsers();
        if (users.isEmpty()) {
            throw new IllegalStateException("payments-hub cannot start: boa.security.users is empty");
        }
        boolean local = environment.acceptsProfiles(Profiles.of("local"));
        String localHash = local && StringUtils.hasText(directory.getLocalPassword())
                ? passwordEncoder().encode(directory.getLocalPassword())
                : null;
        Map<String, String> hashes = new HashMap<>();
        for (UserDirectoryProperties.Entry user : users) {
            String password = user.getPassword();
            if (!StringUtils.hasText(password)) {
                if (localHash == null) {
                    throw new IllegalStateException("payments-hub cannot start: no password hash for user "
                            + user.getUsername() + (local ? " (set PMT_LOCAL_USER_PASSWORD)" : ""));
                }
                password = localHash;
            } else if (!HASHED.matcher(password).matches()) {
                throw new IllegalStateException("payments-hub cannot start: the password for user "
                        + user.getUsername() + " must be a hash such as {bcrypt}..., not plain text");
            }
            hashes.put(user.getUsername(), password);
        }
        return hashes;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }
}
