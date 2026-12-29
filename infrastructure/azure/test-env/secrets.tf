# Generated fresh on every apply and written only to Postgres and Key Vault (write-only), never to state.
locals {
  keycloak_secrets = toset(["keycloak-admin", "merchant-demo-a", "merchant-demo-b", "keycloak-merchant-service", "pssp-operator", "payment-service"])
}

ephemeral "random_password" "pg_admin" {
  length  = 40
  special = false
}

ephemeral "random_password" "service" {
  for_each = var.service_databases
  length   = 40
  special  = false
}

ephemeral "random_password" "keycloak" {
  for_each = local.keycloak_secrets
  length   = 40
  special  = false
}

resource "azurerm_key_vault_secret" "pg_admin" {
  name             = "pg-admin-password"
  key_vault_id     = azurerm_key_vault.this.id
  value_wo         = ephemeral.random_password.pg_admin.result
  value_wo_version = 1
  content_type     = "password"
  depends_on       = [azurerm_key_vault_access_policy.deployer]
}

resource "azurerm_key_vault_secret" "service" {
  for_each         = var.service_databases
  name             = "pg-${replace(each.key, "_", "-")}-password"
  key_vault_id     = azurerm_key_vault.this.id
  value_wo         = ephemeral.random_password.service[each.key].result
  value_wo_version = 1
  content_type     = "password"
  depends_on       = [azurerm_key_vault_access_policy.deployer]
}

resource "azurerm_key_vault_secret" "keycloak" {
  for_each         = local.keycloak_secrets
  name             = "${each.key}-secret"
  key_vault_id     = azurerm_key_vault.this.id
  value_wo         = ephemeral.random_password.keycloak[each.key].result
  value_wo_version = 1
  content_type     = "password"
  depends_on       = [azurerm_key_vault_access_policy.deployer]
}
