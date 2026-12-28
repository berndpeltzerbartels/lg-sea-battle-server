package dev.meak.context;

import dev.meak.context.IntegrationTestContext.UserContextFaker;
import dev.meak.auth.UserAccount;
import dev.meak.http.RestControllerService;

/** Real MEAK DOM/validation tests without creating game services, schedulers or application repositories. */
public final class IsolatedAdminPageContext {
    private final AppContext context;
    private final UserContextFaker user;
    private final UserAccount account;

    public IsolatedAdminPageContext(Object service, Class<?> page, Class<?> validator, UserAccount account, Object... dependencies) {
        var builder = isolatedBuilder();
        user = new UserContextFaker();
        this.account = account;
        context = builder.withMeak().withSingleton(user).withSingleton(service).withSingletons(dependencies)
                .withSingletonClass(page).withSingletonClass(validator)
                .withSingletonClass(dev.meak.seabattle.webapp.validation.RangeValidator.class)
                .withSingletonClass(TestUserAccountService.class)
                .withSingletonClass(TestLocalCredentialService.class).build();
    }

    public static RestControllerService httpControllers(Object... singletons) {
        return isolatedBuilder().withMeak().withSingletons(singletons)
                .withSingletonClass(TestUserAccountService.class)
                .withSingletonClass(TestLocalCredentialService.class).build()
                .getSingleton(RestControllerService.class);
    }

    private static AppContextBuilderImpl isolatedBuilder() {
        return new AppContextBuilderImpl() {
            @Override protected PackageScanResult scanResult(Annotations annotations) {
                var result = super.scanResult(annotations);
                result.getAnnotatedComponentClasses().removeIf(type -> type.getName().startsWith("dev.meak.seabattle."));
                result.getProxyInterfacesByFactory().values().forEach(types ->
                        types.removeIf(type -> type.getName().startsWith("dev.meak.seabattle.")));
                return result;
            }
        };
    }

    public TestClient openPage(String uri) {
        var environment = new IntegrationTestEnvironment(new BackendBridge(context.getSingleton(RestControllerService.class), user, account));
        environment.getIntegrationTestScript().reset();
        var client = new TestClient(context, environment);
        client.openPage(uri);
        return client;
    }
}
