package tw.com.tymbackend.core.config.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import tw.com.ty.common.security.config.BaseSecurityConfig;

/**
 * TY Multiverse Backend Security 配置
 *
 * <p>
 * 基于 AGENTS.md 的端点定义进行集中权限配置：
 * </p>
 * <ul>
 * <li>SELECT 系列：GET 请求，已认证用户即可访问</li>
 * <li>INSERT/UPDATE/DELETE 系列：POST/PUT/DELETE 请求，需要认证</li>
 * <li>批量删除：DELETE *all 请求，仅管理员可访问</li>
 * <li>公共路径：健康检查、Swagger、认证端点部分公开</li>
 * </ul>
 *
 * <p>
 * 架构说明：
 * </p>
 * <ul>
 * <li>Gateway 已验证 Token 有效性（粗粒度路由级别）</li>
 * <li>Backend 通过 HttpSecurity 配置方法级别权限控制（细粒度）</li>
 * <li>实现深度防御：即使 Gateway 被绕过，Backend 仍有保护</li>
 * </ul>
 *
 * @author TY Backend Team
 * @version 1.0
 * @since 2025
 * @see BaseSecurityConfig
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@Import(BaseSecurityConfig.class)
public class SecurityConfig {

    @Value("${keycloak.auth-server-url}")
    private String keycloakAuthServerUrl;

    @Value("${keycloak.realm}")
    private String keycloakRealm;

    @Value("${JWT_POLICY_OBSERVE:false}")
    private boolean observeJwtPolicy;

    @Value("${JWT_POLICY_EXPECTED_AUDIENCE:}")
    private String observedJwtAudience;

    @Value("${security.disable-all:false}")
    private boolean disableAllSecurity;

    @Value("${project.env:}")
    private String projectEnv;

    @Value("${internal.write-token:}")
    private String internalWriteToken;

    private static final String SHEET_SYNC_CLIENT = "people-sheet-sync";

    private static boolean isAdminOrSheetSync(org.springframework.security.core.Authentication authentication) {
        return authentication.getAuthorities().stream().anyMatch(a -> "ROLE_manage-users".equals(a.getAuthority()))
                || (authentication instanceof org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken jwt
                        && SHEET_SYNC_CLIENT.equals(jwt.getToken().getClaimAsString("azp")));
    }

    /**
     * 全局 Security Filter Chain 配置
     *
     * <p>
     * 按照 AGENTS.md 端点定义配置权限：
     * </p>
     * <ul>
     * <li>使用 Ant 路径匹配器进行精确控制</li>
     * <li>优先级：从具体到通用（permitAll -> authenticated -> hasRole）</li>
     * <li>最后兜底：所有未匹配请求都需要认证</li>
     * <li>開發模式：security.disable-all=true 時完全開放所有端點</li>
     * </ul>
     */
    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .cors(Customizer.withDefaults()) // Apply MVC CORS rules before token authentication.
                // CSRF 保护：REST API 无需 CSRF
                .csrf(csrf -> csrf.disable())

                // Session 管理：无状态（JWT）
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS));

        // 開發測試模式：完全禁用安全性
        // #3 防呆：disable-all 只允許在本地/開發環境生效，避免生產環境誤設環境變數造成全面開放
        if (disableAllSecurity) {
            boolean isLocalEnv = projectEnv == null
                    || projectEnv.isBlank()
                    || projectEnv.toLowerCase().startsWith("local")
                    || projectEnv.toLowerCase().startsWith("dev");
            if (isLocalEnv) {
                org.slf4j.LoggerFactory.getLogger(SecurityConfig.class)
                        .warn("⚠️ SECURITY_DISABLE_ALL=true：已完全禁用安全性（僅限本地/開發環境 env={}）", projectEnv);
                http.authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
                return http.build();
            }
            // 生產類環境：拒絕生效，強制套用正常安全性設定
            org.slf4j.LoggerFactory.getLogger(SecurityConfig.class)
                    .error("🚨 偵測到 SECURITY_DISABLE_ALL=true 但 project.env={} 非本地環境，已忽略此設定並維持正常安全性。",
                            projectEnv);
        }

        // #1 內部寫入 Token（混合驗證）：變更類端點帶有效 X-Internal-Token 時注入機器身分，
        // 否則由下方 authenticated()/hasRole() 規則搭配 JWT 驗證。堵住未驗證的寫入／刪除。
        http.addFilterBefore(new InternalWriteTokenFilter(internalWriteToken),
                UsernamePasswordAuthenticationFilter.class);

        // 正常安全性配置：基于 AGENTS.md 的端点定义
        // 注意：requestMatchers 路徑不應包含 context-path（/tymb）
        http.authorizeHttpRequests(auth -> auth

                // ========================================
                // 公共路径：完全开放，无需任何认证
                // ========================================
                .requestMatchers("/actuator/**").permitAll() // Spring Boot Actuator
                .requestMatchers("/health/**").permitAll() // 健康检查
                .requestMatchers("/swagger-ui/**").permitAll() // Swagger UI
                .requestMatchers("/v3/api-docs/**").permitAll() // API 文档
                .requestMatchers("/webjars/**").permitAll() // Swagger 静态资源
                .requestMatchers("/auth/visitor").permitAll() // 访客端点
                .requestMatchers("/auth/health").permitAll() // 认证健康检查
                .requestMatchers("/keycloak/**").permitAll() // Keycloak 所有端点（包含 introspect）
                .requestMatchers(HttpMethod.GET, "/resources/**").permitAll() // 研究區公開資料（公司產品 mapping）

                // /learn needs a login (2026-11-03: the guest quizzes are gone). Every registered member has one; the mentor
                // endpoints are further restricted inside LearnController.
                .requestMatchers("/learn/**", "/palais-access/**").authenticated()
                .requestMatchers(HttpMethod.POST, "/my-runs/phone").permitAll() // X-Upload-Key of one member, checked in MyRunsController
                .requestMatchers("/my-runs", "/my-runs/**").authenticated() // each member's own runs, by token subject (MyRunsController)

                // ========================================
                // SELECT 系列：GET 请求，完全开放，无需认证
                // ========================================
                .requestMatchers(HttpMethod.GET, "/people/**").permitAll() // People 查询 - 完全开放
                .requestMatchers(HttpMethod.GET, "/weapons/**").permitAll() // Weapon 查询 - 完全开放
                .requestMatchers(HttpMethod.GET, "/gallery/**").permitAll() // Gallery 查询 - 完全开放
                .requestMatchers(HttpMethod.GET, "/api/**").permitAll() // Async API 查询 - 完全开放
                .requestMatchers(HttpMethod.GET, "/deckofcards/**").permitAll() // Deckofcards 查询 - 完全开放
                .requestMatchers(HttpMethod.GET, "/ckeditor/**").permitAll() // CKEditor 查询 - 完全开放

                // ========================================
                // 特殊查询端点：POST 请求但用于查询，也完全开放
                // ========================================
                .requestMatchers(HttpMethod.POST, "/people/get-all").permitAll() // People get-all 查询 - 完全开放
                .requestMatchers(HttpMethod.POST, "/people/get-by-name").permitAll() // People get-by-name 查询 - 完全开放
                .requestMatchers(HttpMethod.POST, "/people/names").permitAll() // People names 查询 - 完全开放
                .requestMatchers(HttpMethod.POST, "/people/batchDamageWithWeapon").permitAll() // 傷害計算 (POST 查询)
                // 注意：Gallery 僅 getAll 是 POST 查询，其餘 POST（save/update/delete）為變更類，
                // 不可用 /gallery/** 通配放行，否則會繞過下方寫入規則
                .requestMatchers(HttpMethod.POST, "/gallery/getAll").permitAll() // Gallery getAll 查询 - 完全开放
                .requestMatchers(HttpMethod.POST, "/gallery/getById").permitAll() // Gallery getById 查询 - 完全开放
                .requestMatchers(HttpMethod.POST, "/ckeditor/get-content").permitAll() // CKEditor 讀取內容（前端以 POST 查詢）

                // ========================================
                // 批量刪除（破壞性）：需 manage-users 角色或內部 Token
                // ========================================
                .requestMatchers(HttpMethod.POST, "/people/delete-all").hasRole("manage-users") // 批量刪除 People
                .requestMatchers(HttpMethod.DELETE, "/weapons/delete-all").hasRole("manage-users") // 批量刪除 Weapons
                .requestMatchers(HttpMethod.DELETE, "/gallery/delete-all").hasRole("manage-users") // 批量刪除 Gallery

                // ========================================
                // INSERT/UPDATE/DELETE 系列：需 JWT 或 內部 Token（混合驗證）
                // InternalWriteTokenFilter 會在帶有效 X-Internal-Token 時注入身分，
                // 否則由 oauth2ResourceServer 驗證瀏覽器帶來的 Keycloak JWT。
                // ========================================
                // Google Sheet 同步帳號只能做這兩個批次 upsert，不給 manage-users（需排在下方通則之前）
                .requestMatchers(HttpMethod.POST, "/people/insert-multiple", "/weapons/insert-multiple")
                .access((authentication, context) -> new org.springframework.security.authorization.AuthorizationDecision(
                        isAdminOrSheetSync(authentication.get())))

                // People - 修改端点（查询端点已在上方放行）
                .requestMatchers(HttpMethod.POST, "/people/insert").hasRole("manage-users") // People 创建
                .requestMatchers(HttpMethod.POST, "/people/insert-multiple").hasRole("manage-users") // People 批量创建
                .requestMatchers(HttpMethod.POST, "/people/update").hasRole("manage-users") // People 更新
                .requestMatchers(HttpMethod.POST, "/people/delete").hasRole("manage-users") // People 删除
                .requestMatchers(HttpMethod.POST, "/people/relationships/scores/increment").hasRole("manage-users")
                .requestMatchers(HttpMethod.PUT, "/people/**").hasRole("manage-users") // People PUT 更新
                .requestMatchers(HttpMethod.DELETE, "/people/**").hasRole("manage-users") // People DELETE 删除

                // Weapons - 修改端点
                .requestMatchers(HttpMethod.POST, "/weapons/**").hasRole("manage-users") // Weapon 创建
                .requestMatchers(HttpMethod.PUT, "/weapons/**").hasRole("manage-users") // Weapon 更新
                .requestMatchers(HttpMethod.DELETE, "/weapons/**").hasRole("manage-users") // Weapon 删除

                // API - 修改端点
                .requestMatchers(HttpMethod.POST, "/api/**").hasRole("manage-users") // Async API 创建
                .requestMatchers(HttpMethod.PUT, "/api/**").hasRole("manage-users") // Async API 更新
                .requestMatchers(HttpMethod.DELETE, "/api/**").hasRole("manage-users") // Async API 删除

                // People Images - 修改端点
                .requestMatchers(HttpMethod.POST, "/people-images/**").hasRole("manage-users") // People Images 创建
                .requestMatchers(HttpMethod.PUT, "/people-images/**").hasRole("manage-users") // People Images 更新
                .requestMatchers(HttpMethod.DELETE, "/people-images/**").hasRole("manage-users") // People Images 删除

                .requestMatchers(HttpMethod.POST, "/gallery/save").hasRole("manage-users") // Gallery 儲存
                .requestMatchers(HttpMethod.POST, "/gallery/update").hasRole("manage-users") // Gallery 更新
                .requestMatchers(HttpMethod.POST, "/gallery/delete").hasRole("manage-users") // Gallery 删除

                // ========================================
                // 认证端点：需要认证用户
                // ========================================
                .requestMatchers("/auth/admin").authenticated() // Admin 测试端点
                .requestMatchers("/auth/user").authenticated() // User 测试端点
                .requestMatchers("/auth/test").authenticated() // Auth 测试端点
                .requestMatchers("/auth/logout-test").authenticated() // Logout 测试端点

                // ========================================
                // 默认规则：所有未匹配的请求都需要认证
                // ========================================
                .requestMatchers(HttpMethod.GET, "/ai-usage/**").permitAll() // Public aggregate AI usage
                .requestMatchers(HttpMethod.POST, "/ai-usage").permitAll() // Protected by AI usage ingest token
                .requestMatchers(HttpMethod.GET, "/health-data/summary", "/health-data/routes", "/health-data/routes/*").permitAll() // Public running statistics and trimmed routes
                .requestMatchers(HttpMethod.DELETE, "/health-data/routes/*").permitAll() // X-Health-Token
                .requestMatchers(HttpMethod.GET, "/health-data/**").hasAnyRole("manage-users", "palais-checker") // plus PalaisReadGuard
                .requestMatchers(HttpMethod.POST, "/health-data/workouts", "/health-data/daily", "/health-data/daily-lines", "/health-data/workout-tcx").permitAll() // Health ingest token
                .requestMatchers("/diary/agent/**").permitAll() // Checked by DiaryNarrativeController against the diary agent key hash
                // 2026-11-03: default-deny. Keycloak self-registration is open and a new account is a plain "member", who may
                // upload reports (maya-sawa) and take /learn, nothing else. Anything not listed above is owner-only.
                .anyRequest().hasRole("manage-users"))

                // OAuth2 Resource Server：JWT Token 验证
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt
                                .decoder(jwtDecoder())
                                .jwtAuthenticationConverter(jwtAuthenticationConverter())));

        return http.build();
    }

    /**
     * JWT Decoder 配置
     *
     * <p>
     * 从 Keycloak 获取公钥验证 JWT Token
     * </p>
     * <ul>
     * <li>使用 JWK Set URI 动态获取公钥</li>
     * <li>支持 Token 自动刷新和吊销检查</li>
     * </ul>
     */
    @Bean
    public JwtDecoder jwtDecoder() {
        String jwkSetUri = keycloakAuthServerUrl + "/realms/" + keycloakRealm + "/protocol/openid-connect/certs";
        JwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri).build();
        if (!observeJwtPolicy || observedJwtAudience.isBlank()) {
            return decoder;
        }
        var logger = org.slf4j.LoggerFactory.getLogger(JwtPolicyObservation.class);
        var observer = new JwtPolicyObservation(keycloakAuthServerUrl + "/realms/" + keycloakRealm, observedJwtAudience,
                event -> logger.info("jwt_policy_observation reason={} azp={} route={}", event.reason(), event.azp(), event.route()));
        return token -> observer.observe(decoder.decode(token), currentRoute());
    }

    /** The request being authenticated, as "GET /path" without query or identifiers; "unknown" outside a request. */
    private static String currentRoute() {
        if (org.springframework.web.context.request.RequestContextHolder.getRequestAttributes()
                instanceof org.springframework.web.context.request.ServletRequestAttributes attributes) {
            return JwtPolicyObservation.route(attributes.getRequest().getMethod(), attributes.getRequest().getRequestURI());
        }
        return "unknown";
    }

    /**
     * JWT Authentication Converter 配置
     *
     * <p>
     * 从 Keycloak JWT Token 中提取角色信息
     * </p>
     * <ul>
     * <li>从 realm_access.roles 中提取角色</li>
     * <li>自动添加 ROLE_ 前缀以匹配 Spring Security 的角色格式</li>
     * <li>支持 @PreAuthorize("hasRole('manage-users')") 等注解</li>
     * </ul>
     *
     * <p>
     * Keycloak JWT Token 格式示例：
     * </p>
     * 
     * <pre>
     * {
     *   "realm_access": {
     *     "roles": ["manage-users", "user"]
     *   }
     * }
     * </pre>
     *
     * <p>
     * 转换后的 Spring Security Authorities：
     * </p>
     * 
     * <pre>
     * [ROLE_manage-users, ROLE_user]
     * </pre>
     */
    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter() {
        // 创建自定义的 Converter，从 Keycloak JWT token 中提取角色
        Converter<Jwt, Collection<GrantedAuthority>> keycloakAuthoritiesConverter = jwt -> {
            Collection<GrantedAuthority> authorities = new ArrayList<>();

            // 从 Keycloak 的 realm_access.roles 中提取角色
            Map<String, Object> realmAccess = jwt.getClaimAsMap("realm_access");
            if (realmAccess != null) {
                @SuppressWarnings("unchecked")
                List<String> roles = (List<String>) realmAccess.get("roles");
                if (roles != null) {
                    Collection<GrantedAuthority> keycloakAuthorities = roles.stream()
                            .map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                            .collect(Collectors.toList());
                    authorities.addAll(keycloakAuthorities);
                }
            }

            // 也可以从 resource_access 中提取客户端特定角色（可选）
            Map<String, Object> resourceAccess = jwt.getClaimAsMap("resource_access");
            if (resourceAccess != null) {
                // 遍历所有客户端
                for (Map.Entry<String, Object> entry : resourceAccess.entrySet()) {
                    Object clientAccess = entry.getValue();
                    if (clientAccess instanceof Map) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> clientMap = (Map<String, Object>) clientAccess;
                        @SuppressWarnings("unchecked")
                        List<String> clientRoles = (List<String>) clientMap.get("roles");
                        if (clientRoles != null) {
                            Collection<GrantedAuthority> clientAuthorities = clientRoles.stream()
                                    .map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                                    .collect(Collectors.toList());
                            authorities.addAll(clientAuthorities);
                        }
                    }
                }
            }

            return authorities;
        };

        // 使用默认的 JwtGrantedAuthoritiesConverter 提取 scope 权限（如果有）
        JwtGrantedAuthoritiesConverter defaultConverter = new JwtGrantedAuthoritiesConverter();

        // 创建组合 Converter，先提取 scope，再添加 Keycloak 角色
        Converter<Jwt, Collection<GrantedAuthority>> combinedConverter = jwt -> {
            Collection<GrantedAuthority> authorities = new ArrayList<>();

            // 先添加默认的 scope 权限
            authorities.addAll(defaultConverter.convert(jwt));

            // 再添加 Keycloak 角色
            authorities.addAll(keycloakAuthoritiesConverter.convert(jwt));

            return authorities;
        };

        JwtAuthenticationConverter jwtAuthenticationConverter = new JwtAuthenticationConverter();
        jwtAuthenticationConverter.setJwtGrantedAuthoritiesConverter(combinedConverter);

        return jwtAuthenticationConverter;
    }

}
