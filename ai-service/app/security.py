from dataclasses import dataclass
from enum import Enum
from uuid import UUID

import jwt
from fastapi import Depends, Request

from app.errors import ApiException


class Role(str, Enum):
    CUSTOMER = "CUSTOMER"
    AGENT = "AGENT"
    ADMIN = "ADMIN"


@dataclass(frozen=True)
class CurrentUser:
    user_id: UUID
    email: str
    role: Role


def current_user(request: Request) -> CurrentUser:
    """Verifies the access token issued by auth-service (same secret and issuer).

    jjwt picks the HMAC strength from the key length (HS256, HS384 or HS512), so all three
    are accepted; anything else, including "none" and RSA algorithms, is rejected.
    """
    settings = request.app.state.settings
    header = request.headers.get("Authorization", "")
    if not header.startswith("Bearer "):
        raise ApiException(401, "UNAUTHORIZED", "Missing bearer token")
    try:
        claims = jwt.decode(header[7:], settings.jwt_secret, algorithms=["HS256", "HS384", "HS512"],
                            issuer=settings.jwt_issuer, options={"require": ["exp", "sub", "iss"]})
        return CurrentUser(UUID(claims["sub"]), claims.get("email", ""), Role(claims["role"]))
    except (jwt.PyJWTError, KeyError, ValueError):
        raise ApiException(401, "UNAUTHORIZED", "Invalid or expired token")


def require_roles(*roles: Role):
    def check(user: CurrentUser = Depends(current_user)) -> CurrentUser:
        if user.role not in roles:
            raise ApiException(403, "FORBIDDEN", "Not allowed for role " + user.role.value)
        return user
    return check
