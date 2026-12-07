package example.tasks;

import io.github.acwilan.laravel4j.core.Authorization;
import io.github.acwilan.laravel4j.core.SessionAuth.User;

final class TaskPolicy implements Authorization.Policy<User, TaskPolicy.Ability, Tasks.OwnedTask> {
    enum Ability { VIEW, UPDATE, DELETE }

    @Override
    public boolean allows(User user, Ability ability, Tasks.OwnedTask resource) {
        return switch (ability) {
            case VIEW, UPDATE, DELETE -> Long.valueOf(user.id()).equals(resource.ownerId());
        };
    }
}
