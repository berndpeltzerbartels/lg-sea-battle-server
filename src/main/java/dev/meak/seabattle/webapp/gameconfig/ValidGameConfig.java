package dev.meak.seabattle.webapp.gameconfig;

import dev.meak.validation.Validate;
import java.lang.annotation.*;

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Validate(validatorClass = GameConfigFormValidator.class, globalMessageKey = "gameConfig.invalid")
@interface ValidGameConfig { }
